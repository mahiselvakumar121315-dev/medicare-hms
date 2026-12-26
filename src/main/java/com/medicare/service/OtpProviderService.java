package com.medicare.service;

import com.medicare.config.DBConfig;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Secure Mobile OTP Service for Same-Day Rebooking.
 * - Stores ONLY salted SHA-256 OTP hashes in MySQL (never plaintext).
 * - Never exposes OTP in frontend JSON responses or server stdout logs.
 * - Enforces 5-minute expiration and max 3 retry attempts.
 * - Supports TWILIO, WEBHOOK, or LOCAL_FILE_INBOX (for offline college demo).
 */
public class OtpProviderService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int OTP_EXPIRY_MINUTES = 5;
    private static final int MAX_ATTEMPTS = 3;

    public String getProviderMode() {
        return DBConfig.getConfig("MEDICARE_OTP_MODE", "otp.provider.mode", "LOCAL_FILE_INBOX").toUpperCase();
    }

    public Map<String, Object> sendOtpForRebooking(int patientId, int creditId, String enteredPhone) throws SQLException {
        String normalizedEntered = normalizeDigits(enteredPhone);
        if (normalizedEntered.length() < 7) {
            throw new IllegalArgumentException("Please enter your valid registered mobile number.");
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // 1. Validate credit ownership, availability & registered patient mobile number
                String checkSql = """
                    SELECT rc.credit_status, rc.expires_at, rc.cancellation_date, u.phone AS registered_phone
                    FROM rebooking_credits rc
                    JOIN patients p ON rc.patient_id = p.patient_id
                    JOIN users u ON p.user_id = u.user_id
                    WHERE rc.credit_id = ? AND rc.patient_id = ?
                    FOR UPDATE
                    """;
                String registeredPhone;
                try (PreparedStatement ps = conn.prepareStatement(checkSql)) {
                    ps.setInt(1, creditId);
                    ps.setInt(2, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Rebooking credit not found for your account.");
                        }
                        String status = rs.getString("credit_status");
                        Timestamp exp = rs.getTimestamp("expires_at");
                        if (!"AVAILABLE".equals(status) || exp.getTime() <= System.currentTimeMillis()) {
                            throw new IllegalStateException("This rebooking credit is no longer available or has expired.");
                        }
                        registeredPhone = rs.getString("registered_phone");
                    }
                }

                String normalizedReg = normalizeDigits(registeredPhone);
                if (!normalizedReg.equals(normalizedEntered)
                        && !(normalizedReg.length() >= 10 && normalizedEntered.length() >= 10
                        && normalizedReg.endsWith(normalizedEntered.substring(normalizedEntered.length() - 10)))) {
                    throw new IllegalArgumentException("Entered mobile number does not match your registered MediCare phone number.");
                }

                // 2. Invalidate previous unverified OTPs for this credit
                try (PreparedStatement inv = conn.prepareStatement(
                        "UPDATE otp_verifications SET expires_at = NOW() WHERE patient_id = ? AND credit_id = ? AND verified = FALSE")) {
                    inv.setInt(1, patientId);
                    inv.setInt(2, creditId);
                    inv.executeUpdate();
                }

                // 3. Generate 6-digit OTP and store ONLY salted SHA-256 hash
                String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
                byte[] saltBytes = new byte[16];
                RANDOM.nextBytes(saltBytes);
                String salt = Base64.getEncoder().encodeToString(saltBytes);
                String otpHash = sha256Hex(salt + ":" + otp);

                String insSql = """
                    INSERT INTO otp_verifications (purpose, patient_id, credit_id, payment_order_ref, phone_number, otp_salt, otp_hash, attempts, max_attempts, verified, expires_at)
                    VALUES ('REBOOKING', ?, ?, NULL, ?, ?, ?, 0, ?, FALSE, DATE_ADD(NOW(), INTERVAL ? MINUTE))
                    """;
                int otpId;
                try (PreparedStatement ps = conn.prepareStatement(insSql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, patientId);
                    ps.setInt(2, creditId);
                    ps.setString(3, registeredPhone);
                    ps.setString(4, salt);
                    ps.setString(5, otpHash);
                    ps.setInt(6, MAX_ATTEMPTS);
                    ps.setInt(7, OTP_EXPIRY_MINUTES);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to store OTP record");
                        otpId = keys.getInt(1);
                    }
                }

                // 4. Dispatch via configured OTP Provider (never logged to console or returned in JSON)
                String mode = dispatchOtp(registeredPhone, otp, "MediCare DocSlot Rebooking OTP: ");

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("otpId", otpId);
                out.put("otpSent", true);
                out.put("maskedPhone", maskPhone(registeredPhone));
                out.put("expiresInMinutes", OTP_EXPIRY_MINUTES);
                out.put("maxAttempts", MAX_ATTEMPTS);
                out.put("providerMode", mode);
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

    public Map<String, Object> sendOtpForPayment(int patientId, String orderRef, String enteredPhone) throws SQLException {
        String normalizedEntered = normalizeDigits(enteredPhone);
        if (normalizedEntered.length() < 7) {
            throw new IllegalArgumentException("Please enter your valid registered mobile number.");
        }
        if (orderRef == null || orderRef.isBlank()) {
            throw new IllegalArgumentException("Payment orderRef is required.");
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String checkSql = """
                    SELECT py.payment_status, u.phone AS registered_phone
                    FROM payments py
                    JOIN patients p ON py.patient_id = p.patient_id
                    JOIN users u ON p.user_id = u.user_id
                    WHERE py.payment_order_ref = ? AND py.patient_id = ?
                    FOR UPDATE
                    """;
                String registeredPhone;
                try (PreparedStatement ps = conn.prepareStatement(checkSql)) {
                    ps.setString(1, orderRef.trim());
                    ps.setInt(2, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Payment order not found for your account.");
                        }
                        if (!"PENDING".equals(rs.getString("payment_status"))) {
                            throw new IllegalStateException("Payment order is no longer pending (" + rs.getString("payment_status") + ").");
                        }
                        registeredPhone = rs.getString("registered_phone");
                    }
                }

                String normalizedReg = normalizeDigits(registeredPhone);
                if (!normalizedReg.equals(normalizedEntered)
                        && !(normalizedReg.length() >= 10 && normalizedEntered.length() >= 10
                        && normalizedReg.endsWith(normalizedEntered.substring(normalizedEntered.length() - 10)))) {
                    throw new IllegalArgumentException("Entered mobile number does not match your registered MediCare phone number.");
                }

                try (PreparedStatement inv = conn.prepareStatement(
                        "UPDATE otp_verifications SET expires_at = NOW() WHERE patient_id = ? AND payment_order_ref = ? AND purpose = 'PAYMENT' AND verified = FALSE")) {
                    inv.setInt(1, patientId);
                    inv.setString(2, orderRef.trim());
                    inv.executeUpdate();
                }

                String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
                byte[] saltBytes = new byte[16];
                RANDOM.nextBytes(saltBytes);
                String salt = Base64.getEncoder().encodeToString(saltBytes);
                String otpHash = sha256Hex(salt + ":" + otp);

                String insSql = """
                    INSERT INTO otp_verifications (purpose, patient_id, credit_id, payment_order_ref, phone_number, otp_salt, otp_hash, attempts, max_attempts, verified, expires_at)
                    VALUES ('PAYMENT', ?, NULL, ?, ?, ?, ?, 0, ?, FALSE, DATE_ADD(NOW(), INTERVAL ? MINUTE))
                    """;
                int otpId;
                try (PreparedStatement ps = conn.prepareStatement(insSql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, patientId);
                    ps.setString(2, orderRef.trim());
                    ps.setString(3, registeredPhone);
                    ps.setString(4, salt);
                    ps.setString(5, otpHash);
                    ps.setInt(6, MAX_ATTEMPTS);
                    ps.setInt(7, OTP_EXPIRY_MINUTES);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to store payment OTP record");
                        otpId = keys.getInt(1);
                    }
                }

                String mode = dispatchOtp(registeredPhone, otp, "MediCare DocSlot Payment OTP: ");
                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("otpId", otpId);
                out.put("otpSent", true);
                out.put("orderRef", orderRef.trim());
                out.put("maskedPhone", maskPhone(registeredPhone));
                out.put("expiresInMinutes", OTP_EXPIRY_MINUTES);
                out.put("maxAttempts", MAX_ATTEMPTS);
                out.put("providerMode", mode);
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

    public boolean verifyOtpForPayment(int patientId, String orderRef, String enteredOtp) throws SQLException {
        return verifyOtpInternal(patientId, null, orderRef != null ? orderRef.trim() : "", "PAYMENT", enteredOtp);
    }

    public boolean verifyOtpForRebooking(int patientId, int creditId, String enteredOtp) throws SQLException {
        return verifyOtpInternal(patientId, creditId, null, "REBOOKING", enteredOtp);
    }

    private boolean verifyOtpInternal(int patientId, Integer creditId, String orderRef, String purpose, String enteredOtp) throws SQLException {
        if (enteredOtp == null || !enteredOtp.trim().matches("^\\d{6}$")) {
            throw new IllegalArgumentException("Please enter a valid 6-digit OTP.");
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String sql = "REBOOKING".equals(purpose)
                        ? """
                          SELECT otp_id, otp_salt, otp_hash, attempts, max_attempts, verified, expires_at
                          FROM otp_verifications
                          WHERE patient_id = ? AND credit_id = ? AND purpose = 'REBOOKING'
                          ORDER BY otp_id DESC LIMIT 1 FOR UPDATE
                          """
                        : """
                          SELECT otp_id, otp_salt, otp_hash, attempts, max_attempts, verified, expires_at
                          FROM otp_verifications
                          WHERE patient_id = ? AND payment_order_ref = ? AND purpose = 'PAYMENT'
                          ORDER BY otp_id DESC LIMIT 1 FOR UPDATE
                          """;
                int otpId, attempts, maxAttempts;
                String salt, expectedHash;
                boolean alreadyVerified;
                Timestamp expTs;

                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, patientId);
                    if ("REBOOKING".equals(purpose)) {
                        ps.setInt(2, creditId);
                    } else {
                        ps.setString(2, orderRef);
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalStateException("No active OTP request found. Please send a new OTP.");
                        }
                        otpId = rs.getInt("otp_id");
                        salt = rs.getString("otp_salt");
                        expectedHash = rs.getString("otp_hash");
                        attempts = rs.getInt("attempts");
                        maxAttempts = rs.getInt("max_attempts");
                        alreadyVerified = rs.getBoolean("verified");
                        expTs = rs.getTimestamp("expires_at");
                    }
                }

                if (alreadyVerified) {
                    conn.commit();
                    return true;
                }
                if (expTs.getTime() <= System.currentTimeMillis()) {
                    conn.commit();
                    throw new IllegalStateException("OTP has expired. Please request a new OTP.");
                }
                if (attempts >= maxAttempts) {
                    conn.commit();
                    throw new IllegalStateException("Maximum OTP verification attempts exceeded. Please request a new OTP.");
                }

                String candidateHash = sha256Hex(salt + ":" + enteredOtp.trim());
                if (!MessageDigest.isEqual(expectedHash.getBytes(StandardCharsets.UTF_8),
                        candidateHash.getBytes(StandardCharsets.UTF_8))) {
                    int nextAttempts = attempts + 1;
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE otp_verifications SET attempts = ? WHERE otp_id = ?")) {
                        upd.setInt(1, nextAttempts);
                        upd.setInt(2, otpId);
                        upd.executeUpdate();
                    }
                    conn.commit();
                    int remaining = Math.max(0, maxAttempts - nextAttempts);
                    throw new IllegalArgumentException(remaining > 0
                            ? "Incorrect OTP. " + remaining + " attempt(s) remaining."
                            : "Incorrect OTP. Maximum attempts reached; request a new OTP.");
                }

                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE otp_verifications SET verified = TRUE WHERE otp_id = ?")) {
                    upd.setInt(1, otpId);
                    upd.executeUpdate();
                }
                conn.commit();
                return true;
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

    private String dispatchOtp(String phone, String otp, String prefix) {
        String mode = getProviderMode();
        String smsBody = prefix + otp + " (Valid for " + OTP_EXPIRY_MINUTES + " mins. Do not share.)";

        if ("TWILIO".equals(mode)) {
            String sid = DBConfig.getConfig("TWILIO_ACCOUNT_SID", "otp.twilio.account_sid", "");
            String tok = DBConfig.getConfig("TWILIO_AUTH_TOKEN", "otp.twilio.auth_token", "");
            String from = DBConfig.getConfig("TWILIO_FROM_NUMBER", "otp.twilio.from_number", "");
            if (sid.isBlank() || tok.isBlank() || from.isBlank()) {
                throw new IllegalStateException("Twilio OTP provider selected but credentials are missing.");
            }
            sendTwilioSms(sid, tok, from, phone, smsBody);
            return "TWILIO";
        }

        if ("WEBHOOK".equals(mode)) {
            String url = DBConfig.getConfig("OTP_WEBHOOK_URL", "otp.webhook.url", "");
            String apiKey = DBConfig.getConfig("OTP_WEBHOOK_API_KEY", "otp.webhook.api_key", "");
            if (url.isBlank()) {
                throw new IllegalStateException("Webhook OTP provider selected but otp.webhook.url is missing.");
            }
            sendWebhookSms(url, apiKey, phone, smsBody);
            return "WEBHOOK";
        }

        // College demo offline SMS inbox file (kept outside DB, server logs, and HTTP responses)
        String inboxPathStr = DBConfig.getConfig("MEDICARE_OTP_INBOX", "otp.test.inbox.file", "test_sms_inbox/last_sms.txt");
        Path inboxPath = Paths.get(inboxPathStr).toAbsolutePath().normalize();
        try {
            if (inboxPath.getParent() != null) Files.createDirectories(inboxPath.getParent());
            String content = "To: " + phone + System.lineSeparator() + smsBody + System.lineSeparator();
            Files.writeString(inboxPath, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to write test SMS inbox file: " + e.getMessage(), e);
        }
        return "LOCAL_FILE_INBOX";
    }

    private void sendTwilioSms(String sid, String token, String from, String to, String body) {
        try {
            String form = "To=" + URLEncoder.encode(to, StandardCharsets.UTF_8)
                    + "&From=" + URLEncoder.encode(from, StandardCharsets.UTF_8)
                    + "&Body=" + URLEncoder.encode(body, StandardCharsets.UTF_8);
            String auth = Base64.getEncoder().encodeToString((sid + ":" + token).getBytes(StandardCharsets.UTF_8));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.twilio.com/2010-04-01/Accounts/" + sid + "/Messages.json"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Authorization", "Basic " + auth)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form))
                    .build();
            HttpResponse<String> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("Twilio OTP dispatch failed (HTTP " + resp.statusCode() + ")");
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to send SMS via Twilio: " + e.getMessage(), e);
        }
    }

    private void sendWebhookSms(String url, String apiKey, String to, String body) {
        try {
            String json = "{\"to\":\"" + to.replace("\"", "") + "\",\"message\":\"" + body.replace("\"", "") + "\"}";
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json");
            if (!apiKey.isBlank()) b.header("Authorization", "Bearer " + apiKey);
            HttpResponse<String> resp = HttpClient.newHttpClient()
                    .send(b.POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("OTP webhook failed (HTTP " + resp.statusCode() + ")");
            }
        } catch (Exception e) {
            throw new IllegalStateException("Failed to dispatch OTP webhook: " + e.getMessage(), e);
        }
    }

    private String normalizeDigits(String phone) {
        if (phone == null) return "";
        return phone.replaceAll("[^0-9]", "");
    }

    private String maskPhone(String phone) {
        String clean = phone == null ? "" : phone.trim();
        if (clean.length() <= 4) return "****";
        return clean.substring(0, Math.min(3, clean.length() - 4)) + "****" + clean.substring(clean.length() - 4);
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
