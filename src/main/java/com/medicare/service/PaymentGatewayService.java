package com.medicare.service;

import com.medicare.config.DBConfig;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

/**
 * UPI & Gateway Payment Service for DocSlot ₹200 booking fee.
 * Supports real Razorpay HMAC-SHA256 verification when configured,
 * or clearly labelled TEST_PAYMENT_MODE for college demonstration.
 * Never collects, transmits, or stores UPI PIN, card PIN, or CVV.
 */
public class PaymentGatewayService {
    public static final Set<String> SUPPORTED_UPI_METHODS = Set.of(
            "GPAY", "PHONEPE", "PAYTM", "OTHER_UPI", "UPI_QR"
    );

    public String getGatewayMode() {
        String mode = DBConfig.getConfig("MEDICARE_PAYMENT_MODE", "payment.gateway.mode", "TEST_PAYMENT_MODE");
        String keyId = DBConfig.getConfig("RAZORPAY_KEY_ID", "payment.razorpay.key_id", "");
        String secret = DBConfig.getConfig("RAZORPAY_KEY_SECRET", "payment.razorpay.key_secret", "");
        if ("RAZORPAY".equalsIgnoreCase(mode) && !keyId.isBlank() && !secret.isBlank()) {
            return "RAZORPAY";
        }
        return "TEST_PAYMENT_MODE";
    }

    public Map<String, Object> initiatePaymentOrder(int patientId, int slotId, String paymentMethod, double amount) throws SQLException {
        String method = paymentMethod == null ? "GPAY" : paymentMethod.trim().toUpperCase();
        if (!SUPPORTED_UPI_METHODS.contains(method)) {
            throw new IllegalArgumentException("Unsupported payment method. Choose Google Pay, PhonePe, Paytm, Other UPI, or UPI QR.");
        }
        String mode = getGatewayMode();
        String orderRef = "MC-ORD-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();

        try (Connection conn = DBConfig.getConnection()) {
            String sql = """
                INSERT INTO payments (slot_id, patient_id, amount, payment_method, payment_order_ref, gateway_mode, payment_status)
                VALUES (?, ?, ?, ?, ?, ?, 'PENDING')
                """;
            int paymentId;
            try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, slotId);
                ps.setInt(2, patientId);
                ps.setDouble(3, amount);
                ps.setString(4, method);
                ps.setString(5, orderRef);
                ps.setString(6, mode);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) throw new SQLException("Failed to create payment order");
                    paymentId = keys.getInt(1);
                }
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("paymentId", paymentId);
            out.put("orderRef", orderRef);
            out.put("slotId", slotId);
            out.put("amount", amount);
            out.put("paymentMethod", method);
            out.put("gatewayMode", mode);
            out.put("paymentStatus", "PENDING");
            if ("RAZORPAY".equals(mode)) {
                out.put("keyId", DBConfig.getConfig("RAZORPAY_KEY_ID", "payment.razorpay.key_id", ""));
            } else {
                out.put("upiDeepLink", "upi://pay?pa=medicare@upi&pn=MediCare%20HMS&tr=" + orderRef + "&am=200.00&cu=INR");
            }
            return out;
        }
    }

    public Map<String, Object> verifyPaymentResult(int patientId, String orderRef, String outcome,
                                                    String gatewayPaymentId, String gatewaySignature) throws SQLException {
        String mode = getGatewayMode();
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String lockSql = "SELECT * FROM payments WHERE payment_order_ref = ? AND patient_id = ? FOR UPDATE";
                int paymentId;
                int slotId;
                double amount;
                String currentStatus;
                String method;

                try (PreparedStatement ps = conn.prepareStatement(lockSql)) {
                    ps.setString(1, orderRef);
                    ps.setInt(2, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Payment order not found.");
                        }
                        paymentId = rs.getInt("payment_id");
                        slotId = rs.getInt("slot_id");
                        amount = rs.getDouble("amount");
                        currentStatus = rs.getString("payment_status");
                        method = rs.getString("payment_method");
                    }
                }

                if ("SUCCESS".equals(currentStatus)) {
                    throw new IllegalStateException("Duplicate payment prevented: order " + orderRef + " is already verified as SUCCESS.");
                }

                String normalizedOutcome = outcome == null ? "SUCCESS" : outcome.trim().toUpperCase();
                if ("FAILED".equals(normalizedOutcome) || "CANCELLED".equals(normalizedOutcome)) {
                    String failReason = "CANCELLED".equals(normalizedOutcome)
                            ? "Payment cancelled by user in UPI app"
                            : "UPI payment declined or timed out by issuer";
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE payments SET payment_status = ?, failure_reason = ? WHERE payment_id = ?")) {
                        upd.setString(1, normalizedOutcome);
                        upd.setString(2, failReason);
                        upd.setInt(3, paymentId);
                        upd.executeUpdate();
                    }
                    conn.commit();
                    Map<String, Object> failed = new LinkedHashMap<>();
                    failed.put("paymentId", paymentId);
                    failed.put("orderRef", orderRef);
                    failed.put("slotId", slotId);
                    failed.put("paymentStatus", normalizedOutcome);
                    failed.put("failureReason", failReason);
                    return failed;
                }

                // Enforce mandatory Phone & Mobile OTP verification for this payment order before completing SUCCESS
                String otpCheckSql = """
                    SELECT verified FROM otp_verifications
                    WHERE patient_id = ? AND payment_order_ref = ? AND purpose = 'PAYMENT' AND verified = TRUE
                    ORDER BY otp_id DESC LIMIT 1
                    """;
                try (PreparedStatement oPs = conn.prepareStatement(otpCheckSql)) {
                    oPs.setInt(1, patientId);
                    oPs.setString(2, orderRef);
                    try (ResultSet oRs = oPs.executeQuery()) {
                        if (!oRs.next()) {
                            throw new SecurityException("Complete mobile phone & OTP verification before confirming payment.");
                        }
                    }
                }

                // Verify SUCCESS cryptographically if real Razorpay mode is configured
                String txnRef;
                if ("RAZORPAY".equals(mode)) {
                    if (gatewayPaymentId == null || gatewaySignature == null) {
                        throw new SecurityException("Gateway payment ID and signature are required.");
                    }
                    String secret = DBConfig.getConfig("RAZORPAY_KEY_SECRET", "payment.razorpay.key_secret", "");
                    String expectedSig = hmacSha256Hex(orderRef + "|" + gatewayPaymentId, secret);
                    if (!MessageDigest.isEqual(expectedSig.getBytes(StandardCharsets.UTF_8),
                            gatewaySignature.getBytes(StandardCharsets.UTF_8))) {
                        throw new SecurityException("Payment gateway signature verification failed.");
                    }
                    txnRef = gatewayPaymentId;
                } else {
                    txnRef = "MC-TXN-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
                }

                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE payments SET payment_status = 'SUCCESS', transaction_reference = ?, failure_reason = NULL WHERE payment_id = ?")) {
                    upd.setString(1, txnRef);
                    upd.setInt(2, paymentId);
                    upd.executeUpdate();
                }

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("paymentId", paymentId);
                out.put("orderRef", orderRef);
                out.put("slotId", slotId);
                out.put("amount", amount);
                out.put("paymentMethod", method);
                out.put("gatewayMode", mode);
                out.put("transactionReference", txnRef);
                out.put("paymentStatus", "SUCCESS");
                return out;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                if (e instanceof RuntimeException re) throw re;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    private String hmacSha256Hex(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : raw) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC calculation failed", e);
        }
    }
}
