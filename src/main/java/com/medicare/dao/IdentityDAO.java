package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/**
 * JDBC DAO for Feature Two: MediCare One-ID Unified Patient Identity,
 * CSPRNG Non-Sequential IDs (MC-PAT-XXXXXXXX), Hashed OTP Verification,
 * Revocable Hash-Only QR Tokens, and Unified Patient Access Audit Trails.
 */
public class IdentityDAO {
    private static final SecureRandom CSPRNG = new SecureRandom();

    public String generateUniqueMedicareIdInTx(Connection conn, int patientId, String initialStatus) throws SQLException {
        // Never duplicate One-ID for existing patient
        try (PreparedStatement chk = conn.prepareStatement("SELECT medicare_id FROM patient_identity WHERE patient_id = ? FOR UPDATE")) {
            chk.setInt(1, patientId);
            try (ResultSet rs = chk.executeQuery()) {
                if (rs.next()) return rs.getString("medicare_id");
            }
        }

        String candidate = null;
        for (int i = 0; i < 12; i++) {
            byte[] b = new byte[4];
            CSPRNG.nextBytes(b);
            StringBuilder sb = new StringBuilder("MC-PAT-");
            for (byte x : b) sb.append(String.format("%02X", x));
            String tryId = sb.toString();
            try (PreparedStatement chk = conn.prepareStatement("SELECT 1 FROM patient_identity WHERE medicare_id = ?")) {
                chk.setString(1, tryId);
                try (ResultSet rs = chk.executeQuery()) {
                    if (!rs.next()) {
                        candidate = tryId;
                        break;
                    }
                }
            }
        }
        if (candidate == null) {
            throw new SQLException("Failed to generate collision-free MediCare One-ID.");
        }

        try (PreparedStatement ins = conn.prepareStatement(
                "INSERT INTO patient_identity (patient_id, medicare_id, verification_status) VALUES (?, ?, ?)")) {
            ins.setInt(1, patientId);
            ins.setString(2, candidate);
            ins.setString(3, initialStatus != null ? initialStatus : "PENDING");
            ins.executeUpdate();
        }
        return candidate;
    }

    public String ensureMedicareId(int patientId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String id = generateUniqueMedicareIdInTx(conn, patientId, "PENDING");
                conn.commit();
                return id;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public Map<String, Object> getIdentitySummary(int patientId) throws SQLException {
        ensureMedicareId(patientId);
        String sql = """
            SELECT pi.*, p.blood_group, p.date_of_birth, p.gender, p.city, p.allergies,
                   p.emergency_contact_name, p.emergency_contact_phone,
                   u.full_name, u.email, u.phone, u.is_active
            FROM patient_identity pi
            JOIN patients p ON pi.patient_id = p.patient_id
            JOIN users u ON p.user_id = u.user_id
            WHERE pi.patient_id = ?
            """;
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                out.put("medicareId", rs.getString("medicare_id"));
                out.put("verificationStatus", rs.getString("verification_status"));
                out.put("duplicateReported", rs.getBoolean("duplicate_reported"));
                out.put("duplicateNotes", rs.getString("duplicate_notes"));
                out.put("fullName", rs.getString("full_name"));
                out.put("bloodGroup", rs.getString("blood_group"));
                out.put("city", rs.getString("city"));
                out.put("maskedPhone", maskContact(rs.getString("phone"), "PHONE"));
                out.put("maskedEmail", maskContact(rs.getString("email"), "EMAIL"));
                out.put("accountActive", rs.getBoolean("is_active"));
                out.put("createdAt", rs.getTimestamp("created_at").toString());
            }
            // Active/recent QR tokens metadata (never returns hashes or plaintext)
            List<Map<String, Object>> qrs = new ArrayList<>();
            try (PreparedStatement qPs = conn.prepareStatement("""
                    SELECT qr_id, purpose, created_at, expires_at, revoked_at, status
                    FROM patient_qr_tokens WHERE patient_id = ? ORDER BY created_at DESC LIMIT 10
                    """)) {
                qPs.setInt(1, patientId);
                try (ResultSet qRs = qPs.executeQuery()) {
                    while (qRs.next()) {
                        Map<String, Object> q = new LinkedHashMap<>();
                        q.put("qrId", qRs.getInt("qr_id"));
                        q.put("purpose", qRs.getString("purpose"));
                        q.put("status", qRs.getString("status"));
                        q.put("createdAt", qRs.getTimestamp("created_at").toString());
                        q.put("expiresAt", qRs.getTimestamp("expires_at").toString());
                        q.put("revokedAt", qRs.getTimestamp("revoked_at") != null ? qRs.getTimestamp("revoked_at").toString() : null);
                        qrs.add(q);
                    }
                }
            }
            out.put("qrTokens", qrs);
            out.put("accessAudits", listAuditForPatientInConn(conn, patientId));
        }
        return out;
    }

    public Map<String, Object> issueRevocableQrToken(int patientId, int actorUserId, String purpose, int validMinutes, String ip) throws SQLException {
        ensureMedicareId(patientId);
        int mins = Math.max(5, Math.min(validMinutes > 0 ? validMinutes : 60, 1440));
        byte[] rnd = new byte[16];
        CSPRNG.nextBytes(rnd);
        StringBuilder sb = new StringBuilder("MC-IDQR-");
        for (byte b : rnd) sb.append(String.format("%02x", b));
        String rawToken = sb.toString();
        String hash = sha256Hex(rawToken);
        Timestamp expTs = Timestamp.valueOf(AppointmentDAO.nowIst().plusMinutes(mins));

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String stSql = "SELECT verification_status FROM patient_identity WHERE patient_id = ? FOR UPDATE";
                try (PreparedStatement ps = conn.prepareStatement(stSql)) {
                    ps.setInt(1, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && "SUSPENDED".equals(rs.getString("verification_status"))) {
                            throw new IllegalStateException("Cannot issue QR token: identity is suspended.");
                        }
                    }
                }
                int qrId;
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO patient_qr_tokens (patient_id, token_hash, purpose, expires_at, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ins.setInt(1, patientId);
                    ins.setString(2, hash);
                    ins.setString(3, (purpose != null && !purpose.isBlank()) ? purpose.trim() : "CLINICAL_IDENTITY");
                    ins.setTimestamp(4, expTs);
                    ins.executeUpdate();
                    try (ResultSet keys = ins.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to store QR hash");
                        qrId = keys.getInt(1);
                    }
                }
                logAuditInTx(conn, patientId, actorUserId, "PATIENT", "ONEID_QR_ISSUED", "QR_TOKEN", qrId, "ALLOWED",
                        "Issued revocable temporary One-ID QR token (expires " + expTs.toString() + ")", ip);
                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("qrId", qrId);
                out.put("qrToken", rawToken);
                out.put("expiresAt", expTs.toString());
                out.put("purpose", purpose != null ? purpose : "CLINICAL_IDENTITY");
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

    public int revokeQrTokens(int patientId, Integer qrId, int actorUserId, String actorRole, String ip) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int updated;
                if (qrId != null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE patient_qr_tokens SET status = 'REVOKED', revoked_at = NOW() WHERE qr_id = ? AND patient_id = ? AND status = 'ACTIVE'")) {
                        ps.setInt(1, qrId);
                        ps.setInt(2, patientId);
                        updated = ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE patient_qr_tokens SET status = 'REVOKED', revoked_at = NOW() WHERE patient_id = ? AND status = 'ACTIVE'")) {
                        ps.setInt(1, patientId);
                        updated = ps.executeUpdate();
                    }
                }
                logAuditInTx(conn, patientId, actorUserId, actorRole, "ONEID_QR_REVOKED", "QR_TOKEN", qrId, "ALLOWED",
                        "Revoked " + updated + " active QR token(s).", ip);
                conn.commit();
                return updated;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public Map<String, Object> scanQrToken(String rawToken, int actorUserId, String actorRole, String ip) throws SQLException {
        if (rawToken == null || rawToken.isBlank() || !rawToken.trim().startsWith("MC-IDQR-")) {
            throw new IllegalArgumentException("Invalid MediCare One-ID QR token format.");
        }
        String hash = sha256Hex(rawToken.trim());
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String qSql = """
                    SELECT qt.qr_id, qt.patient_id, qt.status, qt.expires_at, qt.purpose,
                           pi.medicare_id, pi.verification_status,
                           p.blood_group, p.allergies, u.full_name, u.is_active
                    FROM patient_qr_tokens qt
                    JOIN patient_identity pi ON qt.patient_id = pi.patient_id
                    JOIN patients p ON qt.patient_id = p.patient_id
                    JOIN users u ON p.user_id = u.user_id
                    WHERE qt.token_hash = ?
                    FOR UPDATE
                    """;
                int qrId, patId;
                String qStatus, purpose, medicareId, verStatus, bloodGroup, allergies, fullName;
                Timestamp expAt;
                boolean userActive;
                try (PreparedStatement ps = conn.prepareStatement(qSql)) {
                    ps.setString(1, hash);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            logAuditInTx(conn, null, actorUserId, actorRole, "ONEID_QR_SCAN", "QR_TOKEN", null, "DENIED",
                                    "Unrecognized QR token scan attempt.", ip);
                            conn.commit();
                            throw new IllegalArgumentException("QR token is invalid or unrecognized.");
                        }
                        qrId = rs.getInt("qr_id");
                        patId = rs.getInt("patient_id");
                        qStatus = rs.getString("status");
                        expAt = rs.getTimestamp("expires_at");
                        purpose = rs.getString("purpose");
                        medicareId = rs.getString("medicare_id");
                        verStatus = rs.getString("verification_status");
                        bloodGroup = rs.getString("blood_group");
                        allergies = rs.getString("allergies");
                        fullName = rs.getString("full_name");
                        userActive = rs.getBoolean("is_active");
                    }
                }

                if (!Set.of("DOCTOR", "RECEPTIONIST", "ADMIN").contains(actorRole)) {
                    logAuditInTx(conn, patId, actorUserId, actorRole, "ONEID_QR_SCAN", "QR_TOKEN", qrId, "DENIED",
                            "Unauthorized role (" + actorRole + ") attempted to scan One-ID QR.", ip);
                    conn.commit();
                    throw new SecurityException("Only authorized hospital staff (Doctor, Receptionist, Admin) may scan One-ID QR tokens.");
                }
                if ("REVOKED".equals(qStatus)) {
                    logAuditInTx(conn, patId, actorUserId, actorRole, "ONEID_QR_SCAN", "QR_TOKEN", qrId, "DENIED",
                            "Rejected revoked One-ID QR token.", ip);
                    conn.commit();
                    throw new IllegalStateException("This One-ID QR token has been revoked by the patient.");
                }
                if ("EXPIRED".equals(qStatus) || expAt == null || !expAt.toLocalDateTime().isAfter(AppointmentDAO.nowIst())) {
                    try (PreparedStatement upd = conn.prepareStatement("UPDATE patient_qr_tokens SET status = 'EXPIRED' WHERE qr_id = ?")) {
                        upd.setInt(1, qrId);
                        upd.executeUpdate();
                    }
                    logAuditInTx(conn, patId, actorUserId, actorRole, "ONEID_QR_SCAN", "QR_TOKEN", qrId, "DENIED",
                            "Rejected expired One-ID QR token.", ip);
                    conn.commit();
                    throw new IllegalStateException("This One-ID QR token has expired.");
                }
                if (!userActive || "SUSPENDED".equals(verStatus)) {
                    logAuditInTx(conn, patId, actorUserId, actorRole, "ONEID_QR_SCAN", "QR_TOKEN", qrId, "DENIED",
                            "Account/identity is suspended or inactive.", ip);
                    conn.commit();
                    throw new IllegalStateException("Patient identity is suspended.");
                }

                logAuditInTx(conn, patId, actorUserId, actorRole, "ONEID_QR_SCAN", "QR_TOKEN", qrId, "ALLOWED",
                        "Staff verified minimum identity profile (" + purpose + ").", ip);
                conn.commit();

                // Minimum necessary identity response (NO medical history, passwords, or raw IDs exposed unnecessarily)
                Map<String, Object> minInfo = new LinkedHashMap<>();
                minInfo.put("medicareId", medicareId);
                minInfo.put("fullName", fullName);
                minInfo.put("verificationStatus", verStatus);
                minInfo.put("bloodGroup", bloodGroup);
                minInfo.put("allergiesSummary", allergies != null ? allergies : "None declared");
                minInfo.put("purpose", purpose);
                return minInfo;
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

    public Map<String, Object> sendIdentityOtp(Integer patientId, Integer userId, String contactType, String contactValue, String ip) throws SQLException {
        String cType = "EMAIL".equalsIgnoreCase(contactType) ? "EMAIL" : "PHONE";
        if (contactValue == null || contactValue.isBlank()) {
            throw new IllegalArgumentException("Contact value is required for OTP verification.");
        }
        String normalized = contactValue.trim();
        String cHash = sha256Hex(cType + ":" + normalized.toLowerCase());
        String masked = maskContact(normalized, cType);

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Limit resend frequency (max 3 OTPs within 10 mins for same contact hash)
                int recent = 0;
                try (PreparedStatement cntPs = conn.prepareStatement("""
                        SELECT COUNT(*) FROM identity_verification
                        WHERE contact_hash_or_reference = ? AND created_at >= DATE_SUB(NOW(), INTERVAL 10 MINUTE)
                        """)) {
                    cntPs.setString(1, cHash);
                    try (ResultSet rs = cntPs.executeQuery()) {
                        if (rs.next()) recent = rs.getInt(1);
                    }
                }
                if (recent >= 3) {
                    throw new IllegalStateException("OTP resend limit reached. Please wait 10 minutes before requesting another code.");
                }

                String otp = String.format("%06d", CSPRNG.nextInt(1_000_000));
                byte[] saltBytes = new byte[16];
                CSPRNG.nextBytes(saltBytes);
                String salt = Base64.getEncoder().encodeToString(saltBytes);
                String otpHash = sha256Hex(salt + ":" + otp);
                Timestamp expTs = Timestamp.valueOf(AppointmentDAO.nowIst().plusMinutes(5));

                String ins = """
                    INSERT INTO identity_verification
                        (patient_id, user_id, contact_type, contact_hash_or_reference, masked_contact, otp_salt, otp_hash, expires_at, resend_count, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')
                    """;
                try (PreparedStatement ps = conn.prepareStatement(ins)) {
                    if (patientId != null) ps.setInt(1, patientId); else ps.setNull(1, Types.INTEGER);
                    if (userId != null) ps.setInt(2, userId); else ps.setNull(2, Types.INTEGER);
                    ps.setString(3, cType);
                    ps.setString(4, cHash);
                    ps.setString(5, masked);
                    ps.setString(6, salt);
                    ps.setString(7, otpHash);
                    ps.setTimestamp(8, expTs);
                    ps.setInt(9, recent);
                    ps.executeUpdate();
                }

                if (patientId != null) {
                    logAuditInTx(conn, patientId, userId, "PATIENT", "IDENTITY_OTP_SENT", "IDENTITY", patientId, "ALLOWED",
                            "Dispatched hashed OTP to " + masked, ip);
                }
                deliverToLocalInbox(masked, "MediCare One-ID Verification OTP: " + otp + " (valid 5 mins). Never share this code.");
                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("maskedContact", masked);
                out.put("contactType", cType);
                out.put("expiresAt", expTs.toString());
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

    public boolean verifyIdentityOtp(Integer patientId, String contactType, String contactValue, String otp, Integer actorUserId, String ip) throws SQLException {
        if (otp == null || !otp.trim().matches("^\\d{6}$")) {
            throw new IllegalArgumentException("Valid 6-digit OTP is required.");
        }
        String cType = "EMAIL".equalsIgnoreCase(contactType) ? "EMAIL" : "PHONE";
        String cHash = contactValue != null ? sha256Hex(cType + ":" + contactValue.trim().toLowerCase()) : null;

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String sel = patientId != null
                        ? "SELECT * FROM identity_verification WHERE patient_id = ? AND status = 'PENDING' ORDER BY verification_id DESC LIMIT 1 FOR UPDATE"
                        : "SELECT * FROM identity_verification WHERE contact_hash_or_reference = ? AND status = 'PENDING' ORDER BY verification_id DESC LIMIT 1 FOR UPDATE";
                int vid, attempts, maxAttempts;
                String salt, expectedHash;
                Timestamp expAt;
                try (PreparedStatement ps = conn.prepareStatement(sel)) {
                    if (patientId != null) ps.setInt(1, patientId); else ps.setString(1, cHash);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("No active verification challenge found. Request a fresh OTP.");
                        }
                        vid = rs.getInt("verification_id");
                        attempts = rs.getInt("attempts");
                        maxAttempts = rs.getInt("max_attempts");
                        salt = rs.getString("otp_salt");
                        expectedHash = rs.getString("otp_hash");
                        expAt = rs.getTimestamp("expires_at");
                    }
                }

                if (expAt == null || !expAt.toLocalDateTime().isAfter(AppointmentDAO.nowIst())) {
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE identity_verification SET status = 'EXPIRED' WHERE verification_id = ?")) {
                        ps.setInt(1, vid);
                        ps.executeUpdate();
                    }
                    conn.commit();
                    throw new IllegalStateException("OTP expired. Please request a new code.");
                }

                String suppliedHash = sha256Hex(salt + ":" + otp.trim());
                if (!MessageDigest.isEqual(expectedHash.getBytes(StandardCharsets.UTF_8), suppliedHash.getBytes(StandardCharsets.UTF_8))) {
                    int nextAttempts = attempts + 1;
                    String nextStatus = nextAttempts >= maxAttempts ? "LOCKED" : "PENDING";
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE identity_verification SET attempts = ?, status = ? WHERE verification_id = ?")) {
                        ps.setInt(1, nextAttempts);
                        ps.setString(2, nextStatus);
                        ps.setInt(3, vid);
                        ps.executeUpdate();
                    }
                    conn.commit();
                    throw new IllegalArgumentException("LOCKED".equals(nextStatus)
                            ? "Too many invalid OTP attempts. Challenge locked; request a fresh OTP."
                            : "Incorrect OTP (" + (maxAttempts - nextAttempts) + " attempts remaining).");
                }

                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE identity_verification SET status = 'VERIFIED', verified_at = NOW() WHERE verification_id = ?")) {
                    ps.setInt(1, vid);
                    ps.executeUpdate();
                }
                if (patientId != null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE patient_identity SET verification_status = 'VERIFIED' WHERE patient_id = ? AND verification_status <> 'SUSPENDED'")) {
                        ps.setInt(1, patientId);
                        ps.executeUpdate();
                    }
                    logAuditInTx(conn, patientId, actorUserId, "PATIENT", "IDENTITY_VERIFIED", "IDENTITY", patientId, "ALLOWED",
                            "Contact verified via OTP; MediCare One-ID marked VERIFIED.", ip);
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

    public Map<String, Object> getAdminOverview() throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            List<Map<String, Object>> ids = new ArrayList<>();
            String sql = """
                SELECT pi.*, u.user_id, u.full_name, u.email, u.is_active
                FROM patient_identity pi
                JOIN patients p ON pi.patient_id = p.patient_id
                JOIN users u ON p.user_id = u.user_id
                ORDER BY pi.created_at DESC
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("identityId", rs.getInt("identity_id"));
                    m.put("patientId", rs.getInt("patient_id"));
                    m.put("userId", rs.getInt("user_id"));
                    m.put("medicareId", rs.getString("medicare_id"));
                    m.put("fullName", rs.getString("full_name"));
                    m.put("email", rs.getString("email"));
                    m.put("verificationStatus", rs.getString("verification_status"));
                    m.put("duplicateReported", rs.getBoolean("duplicate_reported"));
                    m.put("duplicateNotes", rs.getString("duplicate_notes"));
                    m.put("accountActive", rs.getBoolean("is_active"));
                    m.put("updatedAt", rs.getTimestamp("updated_at").toString());
                    ids.add(m);
                }
            }
            out.put("identities", ids);

            List<Map<String, Object>> audits = new ArrayList<>();
            String aSql = """
                SELECT pa.*, pi.medicare_id, u.full_name AS actor_name
                FROM patient_access_audit pa
                LEFT JOIN patient_identity pi ON pa.patient_id = pi.patient_id
                LEFT JOIN users u ON pa.actor_user_id = u.user_id
                ORDER BY pa.created_at DESC, pa.audit_id DESC
                LIMIT 60
                """;
            try (PreparedStatement ps = conn.prepareStatement(aSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> a = new LinkedHashMap<>();
                    a.put("auditId", rs.getInt("audit_id"));
                    a.put("medicareId", rs.getString("medicare_id"));
                    a.put("actorName", rs.getString("actor_name"));
                    a.put("actorRole", rs.getString("actor_role"));
                    a.put("action", rs.getString("action"));
                    a.put("resourceType", rs.getString("resource_type"));
                    a.put("accessResult", rs.getString("access_result"));
                    a.put("details", rs.getString("details"));
                    a.put("createdAt", rs.getTimestamp("created_at").toString());
                    audits.add(a);
                }
            }
            out.put("audits", audits);
        }
        return out;
    }

    public void adminUpdateIdentityStatus(int patientId, String newStatus, boolean dupReport, String notes, int adminUserId, String ip) throws SQLException {
        if (!Set.of("VERIFIED", "PENDING", "UNVERIFIED", "SUSPENDED").contains(newStatus)) {
            throw new IllegalArgumentException("Invalid verification status.");
        }
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE patient_identity SET verification_status = ?, duplicate_reported = ?, duplicate_notes = ? WHERE patient_id = ?")) {
                    ps.setString(1, newStatus);
                    ps.setBoolean(2, dupReport);
                    ps.setString(3, notes);
                    ps.setInt(4, patientId);
                    if (ps.executeUpdate() == 0) throw new IllegalArgumentException("Patient identity not found.");
                }
                if ("SUSPENDED".equals(newStatus)) {
                    try (PreparedStatement updU = conn.prepareStatement(
                            "UPDATE users u JOIN patients p ON u.user_id = p.user_id SET u.is_active = FALSE WHERE p.patient_id = ?")) {
                        updU.setInt(1, patientId);
                        updU.executeUpdate();
                    }
                    try (PreparedStatement rev = conn.prepareStatement(
                            "UPDATE patient_qr_tokens SET status = 'REVOKED', revoked_at = NOW() WHERE patient_id = ? AND status = 'ACTIVE'")) {
                        rev.setInt(1, patientId);
                        rev.executeUpdate();
                    }
                }
                logAuditInTx(conn, patientId, adminUserId, "ADMIN", "ADMIN_IDENTITY_UPDATE", "IDENTITY", patientId, "ALLOWED",
                        "Admin set identity status=" + newStatus + (dupReport ? " [DUPLICATE_FLAG]" : "") + (notes != null ? ": " + notes : ""), ip);
                conn.commit();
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

    public static void logAuditInTx(Connection conn, Integer patientId, Integer actorUserId, String actorRole,
                                      String action, String resourceType, Integer resourceId, String result,
                                      String details, String ip) throws SQLException {
        String sql = """
            INSERT INTO patient_access_audit
                (patient_id, actor_user_id, actor_role, action, resource_type, resource_id, access_result, details, ip_address)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (patientId != null) ps.setInt(1, patientId); else ps.setNull(1, Types.INTEGER);
            if (actorUserId != null) ps.setInt(2, actorUserId); else ps.setNull(2, Types.INTEGER);
            ps.setString(3, actorRole);
            ps.setString(4, action);
            ps.setString(5, resourceType);
            if (resourceId != null) ps.setInt(6, resourceId); else ps.setNull(6, Types.INTEGER);
            ps.setString(7, result != null ? result : "ALLOWED");
            ps.setString(8, details != null && details.length() > 250 ? details.substring(0, 250) : details);
            ps.setString(9, ip);
            ps.executeUpdate();
        }
    }

    private List<Map<String, Object>> listAuditForPatientInConn(Connection conn, int patientId) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        String sql = """
            SELECT pa.*, u.full_name AS actor_name
            FROM patient_access_audit pa
            LEFT JOIN users u ON pa.actor_user_id = u.user_id
            WHERE pa.patient_id = ?
            ORDER BY pa.created_at DESC, pa.audit_id DESC
            LIMIT 30
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("auditId", rs.getInt("audit_id"));
                    m.put("actorName", rs.getString("actor_name"));
                    m.put("actorRole", rs.getString("actor_role"));
                    m.put("action", rs.getString("action"));
                    m.put("resourceType", rs.getString("resource_type"));
                    m.put("accessResult", rs.getString("access_result"));
                    m.put("details", rs.getString("details"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    private static void deliverToLocalInbox(String target, String message) {
        try {
            String inboxPath = DBConfig.getConfig("MEDICARE_OTP_INBOX", "otp.test.inbox.file", "test_sms_inbox/last_sms.txt");
            Path p = Paths.get(inboxPath).toAbsolutePath().normalize();
            Files.createDirectories(p.getParent());
            Files.writeString(p, "TO: " + target + "\nTIME: " + AppointmentDAO.nowIst() + "\n" + message + "\n", StandardCharsets.UTF_8);
        } catch (IOException ignored) {}
    }

    private static String maskContact(String val, String type) {
        if (val == null || val.isBlank()) return "Not provided";
        String s = val.trim();
        if ("EMAIL".equals(type)) {
            int at = s.indexOf('@');
            if (at <= 1) return "***" + s.substring(Math.max(0, at));
            return s.charAt(0) + "***" + s.substring(at);
        }
        if (s.length() <= 4) return "****";
        return "******" + s.substring(s.length() - 4);
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
