package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core Engine for DocSlot v3 Smart Queue Features:
 * 1. Smart Waiting Time Predictor (historical consult duration + queue + priority + doctor live status)
 * 2. Cryptographic QR Smart Check-in (SHA-256 hash only, single-use replay guard, rate-limited, manual fallback)
 * 3. Smart Queue Delay Compensation (configurable threshold/credit, late-arrival baseline exclusion, audit history)
 */
public class SmartQueueDAO {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ConcurrentHashMap<Integer, Deque<Long>> QR_SCAN_RATE_LIMIT = new ConcurrentHashMap<>();
    private static final int MAX_SCANS_PER_MINUTE = 30;

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static void enforceQrRateLimit(int actorUserId) {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        Deque<Long> q = QR_SCAN_RATE_LIMIT.computeIfAbsent(actorUserId, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) {
                q.pollFirst();
            }
            if (q.size() >= MAX_SCANS_PER_MINUTE) {
                throw new IllegalStateException("Rate limit exceeded: max " + MAX_SCANS_PER_MINUTE + " QR check-in attempts per minute.");
            }
            q.addLast(now);
        }
    }

    /* =========================================================================
       1. SMART WAITING TIME PREDICTOR
       ========================================================================= */

    public Map<String, Object> getWaitPrediction(int appointmentId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> res = calculateAndSaveWaitPrediction(conn, appointmentId);
                conn.commit();
                return res;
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

    public Map<String, Object> calculateAndSaveWaitPrediction(Connection conn, int appointmentId) throws SQLException {
        String apptSql = """
            SELECT a.appointment_id, a.doctor_id, a.appointment_date, a.time_slot, a.token_number,
                   a.status, a.priority, a.consultation_type, a.consultation_started_at,
                   d.live_status, d.delay_minutes, d.default_consult_minutes, d.status_note, d.status_updated_at,
                   du.full_name AS doctor_name, d.specialization
            FROM appointments a
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE a.appointment_id = ?
            LIMIT 1
            """;
        int doctorId;
        LocalDate apptDate;
        String timeSlot, status, priority, doctorStatus, docName, spec, statusNote;
        Integer tokenNum;
        int delayMinutes, defaultConsultMins;
        Timestamp statusUpdatedAt;

        try (PreparedStatement ps = conn.prepareStatement(apptSql)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                doctorId = rs.getInt("doctor_id");
                apptDate = rs.getDate("appointment_date").toLocalDate();
                timeSlot = rs.getString("time_slot");
                tokenNum = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                status = rs.getString("status");
                priority = rs.getString("priority");
                doctorStatus = rs.getString("live_status");
                delayMinutes = rs.getInt("delay_minutes");
                defaultConsultMins = Math.max(5, rs.getInt("default_consult_minutes"));
                statusNote = rs.getString("status_note");
                statusUpdatedAt = rs.getTimestamp("status_updated_at");
                docName = rs.getString("doctor_name");
                spec = rs.getString("specialization");
            }
        }

        // Compute historical consultation average from consultation_logs
        double avgMins = defaultConsultMins;
        int histCount = 0;
        String histSql = "SELECT COUNT(*) AS cnt, AVG(actual_duration_minutes) AS avg_m FROM consultation_logs WHERE doctor_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(histSql)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    histCount = rs.getInt("cnt");
                    if (histCount > 0 && rs.getObject("avg_m") != null) {
                        avgMins = Math.max(5.0, rs.getDouble("avg_m"));
                    }
                }
            }
        }

        // Priority rank: URGENT (1) -> FOLLOW_UP (2) -> NORMAL (3)
        int myRank = priorityRank(priority);
        int myTok = tokenNum != null ? tokenNum : Integer.MAX_VALUE;

        int patientsAhead = 0;
        int extraOngoingRem = 0;

        if (!List.of("CANCELLED", "COMPLETED", "NO_SHOW").contains(status)) {
            String queueSql = """
                SELECT appointment_id, token_number, priority, status, consultation_started_at
                FROM appointments
                WHERE doctor_id = ? AND appointment_date = ?
                  AND status IN ('CONFIRMED', 'CHECKED_IN', 'WAITING', 'IN_CONSULTATION')
                  AND appointment_id <> ?
                """;
            try (PreparedStatement ps = conn.prepareStatement(queueSql)) {
                ps.setInt(1, doctorId);
                ps.setDate(2, java.sql.Date.valueOf(apptDate));
                ps.setInt(3, appointmentId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String otherStatus = rs.getString("status");
                        int otherRank = priorityRank(rs.getString("priority"));
                        int otherTok = rs.getObject("token_number") != null ? rs.getInt("token_number") : Integer.MAX_VALUE;
                        if ("IN_CONSULTATION".equals(otherStatus)) {
                            patientsAhead++;
                            Timestamp st = rs.getTimestamp("consultation_started_at");
                            if (st != null) {
                                long elapsed = Math.max(0, ChronoUnit.MINUTES.between(st.toLocalDateTime(), AppointmentDAO.nowIst()));
                                extraOngoingRem += (int) Math.max(2, Math.round(avgMins) - elapsed);
                            } else {
                                extraOngoingRem += (int) Math.round(avgMins);
                            }
                        } else if (!"IN_CONSULTATION".equals(status)) {
                            boolean isAhead = (otherRank < myRank) || (otherRank == myRank && otherTok < myTok);
                            if (isAhead) patientsAhead++;
                        }
                    }
                }
            }
        }

        // Check doctor_schedule for explicit leave override on apptDate
        boolean onLeaveToday = "ON_LEAVE".equals(doctorStatus) || "OFFLINE".equals(doctorStatus);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT schedule_type FROM doctor_schedule WHERE doctor_id = ? AND schedule_date = ? LIMIT 1")) {
            ps.setInt(1, doctorId);
            ps.setDate(2, java.sql.Date.valueOf(apptDate));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && "LEAVE".equals(rs.getString("schedule_type"))) {
                    onLeaveToday = true;
                }
            }
        }

        String predictorStatus = "READY";
        Integer estWait = 0;
        String formula;

        if ("COMPLETED".equals(status) || "CANCELLED".equals(status) || "NO_SHOW".equals(status) || "IN_CONSULTATION".equals(status)) {
            estWait = 0;
            formula = "Consultation state is " + status;
        } else if (onLeaveToday) {
            predictorStatus = "UNAVAILABLE";
            estWait = null;
            formula = "Doctor status is " + doctorStatus + "; reliable waiting time unavailable.";
        } else {
            int waitingAheadOnly = Math.max(0, patientsAhead - (extraOngoingRem > 0 ? 1 : 0));
            int queueCalc = extraOngoingRem + (int) Math.round(waitingAheadOnly * avgMins);
            int delayAdd = "DELAYED".equals(doctorStatus) ? Math.max(0, delayMinutes)
                    : ("ON_BREAK".equals(doctorStatus) ? Math.max(10, delayMinutes) : 0);
            estWait = Math.max(0, queueCalc + delayAdd);
            formula = String.format("%d ahead x %.0f min avg (%s) + %d min delay/break",
                    patientsAhead, avgMins, histCount > 0 ? (histCount + " historical logs") : "initial baseline", delayAdd);
        }

        Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());
        try (PreparedStatement ins = conn.prepareStatement(
                "INSERT INTO queue_tracking (appointment_id, doctor_id, estimated_wait_minutes, patients_ahead, doctor_status_snapshot, predictor_status, formula_summary, calculated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            ins.setInt(1, appointmentId);
            ins.setInt(2, doctorId);
            if (estWait != null) ins.setInt(3, estWait); else ins.setNull(3, Types.INTEGER);
            ins.setInt(4, patientsAhead);
            ins.setString(5, doctorStatus);
            ins.setString(6, predictorStatus);
            ins.setString(7, formula);
            ins.setTimestamp(8, nowTs);
            ins.executeUpdate();
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appointmentId", appointmentId);
        out.put("appointmentCode", AppointmentDAO.formatAppCode(appointmentId));
        out.put("tokenNumber", tokenNum);
        out.put("tokenCode", AppointmentDAO.formatTokenCode(tokenNum));
        out.put("doctorId", doctorId);
        out.put("doctorName", docName);
        out.put("specialization", spec);
        out.put("appointmentDate", apptDate.toString());
        out.put("timeSlot", timeSlot);
        out.put("queueStatus", status);
        out.put("priority", priority);
        out.put("patientsAhead", patientsAhead);
        out.put("doctorStatus", doctorStatus);
        out.put("delayMinutes", delayMinutes);
        out.put("statusNote", statusNote);
        out.put("estimatedWaitingMinutes", estWait);
        out.put("avgConsultMinutes", Math.round(avgMins * 10.0) / 10.0);
        out.put("historicalSampleCount", histCount);
        out.put("usingHistoricalAvg", histCount > 0);
        out.put("predictorStatus", predictorStatus);
        out.put("formulaSummary", formula);
        out.put("lastUpdatedAt", nowTs.toString());
        out.put("statusUpdatedAt", statusUpdatedAt != null ? statusUpdatedAt.toString() : null);
        out.put("disclaimer", "Waiting times are dynamic estimates based on live queue & doctor status and are not guaranteed. Clinical emergencies may alter queue order.");
        return out;
    }

    public void recalculateDoctorDateQueue(Connection conn, int doctorId, LocalDate date) throws SQLException {
        String sql = """
            SELECT appointment_id FROM appointments
            WHERE doctor_id = ? AND appointment_date = ?
              AND status IN ('CONFIRMED', 'CHECKED_IN', 'WAITING')
            """;
        List<Integer> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, java.sql.Date.valueOf(date));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.add(rs.getInt(1));
            }
        }
        for (int id : ids) {
            calculateAndSaveWaitPrediction(conn, id);
        }
    }

    private static int priorityRank(String priority) {
        if ("URGENT".equalsIgnoreCase(priority)) return 1;
        if ("FOLLOW_UP".equalsIgnoreCase(priority)) return 2;
        return 3;
    }

    /* =========================================================================
       2. CRYPTOGRAPHIC QR SMART CHECK-IN (SHA-256 hash stored; no PII in payload)
       ========================================================================= */

    public void ensureQrRowInTx(Connection conn, int appointmentId, LocalDate apptDate) throws SQLException {
        byte[] rnd = new byte[16];
        RANDOM.nextBytes(rnd);
        StringBuilder hex = new StringBuilder();
        for (byte b : rnd) hex.append(String.format("%02x", b));
        String rawToken = "MCQR-" + appointmentId + "-" + hex;
        String hash = sha256Hex(rawToken);
        Timestamp expiresAt = Timestamp.valueOf(apptDate.atTime(23, 59, 59));

        String sql = """
            INSERT INTO appointment_qr (appointment_id, qr_token_hash, expires_at, is_used)
            VALUES (?, ?, ?, FALSE)
            ON DUPLICATE KEY UPDATE
                qr_token_hash = IF(is_used = FALSE, VALUES(qr_token_hash), qr_token_hash),
                expires_at = IF(is_used = FALSE, VALUES(expires_at), expires_at)
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, appointmentId);
            ps.setString(2, hash);
            ps.setTimestamp(3, expiresAt);
            ps.executeUpdate();
        }
    }

    public Map<String, Object> issueDisplayQrForPatient(int appointmentId, int patientId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String sql = """
                    SELECT a.appointment_id, a.patient_id, a.appointment_date, a.time_slot, a.token_number,
                           a.status, a.consultation_type, a.checked_in_at,
                           du.full_name AS doctor_name, d.specialization, d.hospital_wing,
                           qr.is_used, qr.used_at, qr.expires_at, qr.checkin_method
                    FROM appointments a
                    JOIN doctors d ON a.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    LEFT JOIN appointment_qr qr ON a.appointment_id = qr.appointment_id
                    WHERE a.appointment_id = ? AND a.patient_id = ?
                    FOR UPDATE
                    """;
                LocalDate apptDate;
                String status, timeSlot, docName, spec, wing, consultType, checkinMethod;
                Integer tokenNum;
                boolean isUsed;
                Timestamp usedAt, expAt;

                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, appointmentId);
                    ps.setInt(2, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Appointment not found for your account.");
                        }
                        apptDate = rs.getDate("appointment_date").toLocalDate();
                        timeSlot = rs.getString("time_slot");
                        tokenNum = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                        status = rs.getString("status");
                        consultType = rs.getString("consultation_type");
                        docName = rs.getString("doctor_name");
                        spec = rs.getString("specialization");
                        wing = rs.getString("hospital_wing");
                        isUsed = rs.getBoolean("is_used");
                        usedAt = rs.getTimestamp("used_at");
                        expAt = rs.getTimestamp("expires_at");
                        checkinMethod = rs.getString("checkin_method");
                    }
                }

                if ("CANCELLED".equals(status) || "COMPLETED".equals(status) || "NO_SHOW".equals(status)) {
                    throw new IllegalStateException("QR Check-in unavailable: appointment status is " + status + ".");
                }

                String rawPayload = null;
                if (!isUsed && !"CHECKED_IN".equals(status) && !"IN_CONSULTATION".equals(status)) {
                    if (expAt != null && !expAt.toLocalDateTime().isAfter(AppointmentDAO.nowIst())) {
                        throw new IllegalStateException("QR Check-in code has expired.");
                    }
                    byte[] rnd = new byte[16];
                    RANDOM.nextBytes(rnd);
                    StringBuilder hex = new StringBuilder();
                    for (byte b : rnd) hex.append(String.format("%02x", b));
                    rawPayload = "MCQR-" + appointmentId + "-" + hex;
                    String hash = sha256Hex(rawPayload);
                    Timestamp nextExp = expAt != null ? expAt : Timestamp.valueOf(apptDate.atTime(23, 59, 59));

                    String upsert = """
                        INSERT INTO appointment_qr (appointment_id, qr_token_hash, expires_at, is_used)
                        VALUES (?, ?, ?, FALSE)
                        ON DUPLICATE KEY UPDATE qr_token_hash = VALUES(qr_token_hash), expires_at = VALUES(expires_at)
                        """;
                    try (PreparedStatement up = conn.prepareStatement(upsert)) {
                        up.setInt(1, appointmentId);
                        up.setString(2, hash);
                        up.setTimestamp(3, nextExp);
                        up.executeUpdate();
                    }
                    expAt = nextExp;
                }

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("appointmentId", appointmentId);
                out.put("appointmentCode", AppointmentDAO.formatAppCode(appointmentId));
                out.put("tokenNumber", tokenNum);
                out.put("tokenCode", AppointmentDAO.formatTokenCode(tokenNum));
                out.put("doctorName", docName);
                out.put("specialization", spec);
                out.put("hospitalWing", wing);
                out.put("appointmentDate", apptDate.toString());
                out.put("timeSlot", timeSlot);
                out.put("consultationType", consultType);
                out.put("status", status);
                out.put("qrPayload", rawPayload);
                out.put("expiresAt", expAt != null ? expAt.toString() : null);
                out.put("isUsed", isUsed || "CHECKED_IN".equals(status) || "IN_CONSULTATION".equals(status));
                out.put("usedAt", usedAt != null ? usedAt.toString() : null);
                out.put("checkinMethod", checkinMethod);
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

    public Map<String, Object> verifyQrAndCheckIn(String qrPayload, int actorUserId) throws SQLException {
        enforceQrRateLimit(actorUserId);
        if (qrPayload == null || qrPayload.isBlank() || !qrPayload.trim().startsWith("MCQR-")) {
            throw new IllegalArgumentException("Invalid QR check-in payload.");
        }
        String tokenHash = sha256Hex(qrPayload.trim());

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String sql = "SELECT qr_id, appointment_id, expires_at, is_used FROM appointment_qr WHERE qr_token_hash = ? FOR UPDATE";
                int qrId, appointmentId;
                Timestamp expAt;
                boolean isUsed;
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setString(1, tokenHash);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Invalid or unrecognized QR check-in token.");
                        }
                        qrId = rs.getInt("qr_id");
                        appointmentId = rs.getInt("appointment_id");
                        expAt = rs.getTimestamp("expires_at");
                        isUsed = rs.getBoolean("is_used");
                    }
                }
                if (isUsed) {
                    throw new IllegalStateException("Duplicate QR check-in rejected: this QR code has already been used.");
                }
                if (expAt == null || !expAt.toLocalDateTime().isAfter(AppointmentDAO.nowIst())) {
                    throw new IllegalStateException("Expired QR code rejected: appointment check-in window elapsed.");
                }

                Map<String, Object> res = performCheckInInTx(conn, appointmentId, qrId, actorUserId, "QR_SCAN");
                conn.commit();
                return res;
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

    public Map<String, Object> manualCheckIn(int appointmentId, int actorUserId) throws SQLException {
        enforceQrRateLimit(actorUserId);
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                ensureQrRowInTx(conn, appointmentId, AppointmentDAO.todayIst());
                String qSql = "SELECT qr_id, is_used FROM appointment_qr WHERE appointment_id = ? FOR UPDATE";
                Integer qrId = null;
                boolean isUsed = false;
                try (PreparedStatement ps = conn.prepareStatement(qSql)) {
                    ps.setInt(1, appointmentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            qrId = rs.getInt("qr_id");
                            isUsed = rs.getBoolean("is_used");
                        }
                    }
                }
                if (isUsed) {
                    throw new IllegalStateException("Patient is already checked in for this appointment.");
                }
                Map<String, Object> res = performCheckInInTx(conn, appointmentId, qrId, actorUserId, "MANUAL_FALLBACK");
                conn.commit();
                return res;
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

    private Map<String, Object> performCheckInInTx(Connection conn, int appointmentId, Integer qrId,
                                                   int actorUserId, String method) throws SQLException {
        String fetchSql = """
            SELECT a.*, p.user_id AS pat_user_id, pu.full_name AS patient_name,
                   d.user_id AS doc_user_id, du.full_name AS doctor_name
            FROM appointments a
            JOIN patients p ON a.patient_id = p.patient_id
            JOIN users pu ON p.user_id = pu.user_id
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE a.appointment_id = ?
            FOR UPDATE
            """;
        int patId, docId, patUserId;
        Integer tokenNum;
        LocalDate apptDate;
        String timeSlot, oldStatus, patName, docName, priority, consultType;

        try (PreparedStatement ps = conn.prepareStatement(fetchSql)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Appointment not found.");
                patId = rs.getInt("patient_id");
                docId = rs.getInt("doctor_id");
                patUserId = rs.getInt("pat_user_id");
                tokenNum = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                apptDate = rs.getDate("appointment_date").toLocalDate();
                timeSlot = rs.getString("time_slot");
                oldStatus = rs.getString("status");
                patName = rs.getString("patient_name");
                docName = rs.getString("doctor_name");
                priority = rs.getString("priority");
                consultType = rs.getString("consultation_type");
            }
        }

        if ("VIDEO".equals(consultType)) {
            throw new IllegalStateException("Video consultation appointments do not enter the physical clinic check-in queue. Join online from DocSlot.");
        }

        if ("CANCELLED".equals(oldStatus) || "COMPLETED".equals(oldStatus) || "NO_SHOW".equals(oldStatus)) {
            throw new IllegalStateException("Cannot check in: appointment is " + oldStatus + ".");
        }
        if ("CHECKED_IN".equals(oldStatus) || "IN_CONSULTATION".equals(oldStatus)) {
            throw new IllegalStateException("Only one check-in is allowed per appointment (already " + oldStatus + ").");
        }

        Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());

        if (qrId != null) {
            try (PreparedStatement updQr = conn.prepareStatement(
                    "UPDATE appointment_qr SET is_used = TRUE, used_at = ?, checked_in_by_user_id = ?, checkin_method = ? WHERE qr_id = ? AND is_used = FALSE")) {
                updQr.setTimestamp(1, nowTs);
                updQr.setInt(2, actorUserId);
                updQr.setString(3, method);
                updQr.setInt(4, qrId);
                if (updQr.executeUpdate() != 1) {
                    throw new IllegalStateException("Duplicate QR check-in blocked.");
                }
            }
        }

        try (PreparedStatement updAppt = conn.prepareStatement(
                "UPDATE appointments SET status = 'CHECKED_IN', checked_in_at = ? WHERE appointment_id = ?")) {
            updAppt.setTimestamp(1, nowTs);
            updAppt.setInt(2, appointmentId);
            updAppt.executeUpdate();
        }
        try (PreparedStatement updQt = conn.prepareStatement(
                "UPDATE queue_tokens SET queue_status = 'CHECKED_IN' WHERE appointment_id = ?")) {
            updQt.setInt(1, appointmentId);
            updQt.executeUpdate();
        }

        String tokCode = AppointmentDAO.formatTokenCode(tokenNum);
        String apptCode = AppointmentDAO.formatAppCode(appointmentId);
        if (tokenNum != null) {
            try (PreparedStatement ath = conn.prepareStatement(
                    "INSERT INTO appointment_token_history (appointment_id, patient_id, doctor_id, session_date, token_number, token_code, status, note) VALUES (?, ?, ?, ?, ?, ?, 'CHECKED_IN', ?)")) {
                ath.setInt(1, appointmentId);
                ath.setInt(2, patId);
                ath.setInt(3, docId);
                ath.setDate(4, java.sql.Date.valueOf(apptDate));
                ath.setInt(5, tokenNum);
                ath.setString(6, tokCode);
                ath.setString(7, "Checked in via " + method + " (priority preserved: " + priority + ")");
                ath.executeUpdate();
            }
        }
        try (PreparedStatement ash = conn.prepareStatement(
                "INSERT INTO appointment_status_history (appointment_id, old_status, new_status, changed_by_user_id, note) VALUES (?, ?, 'CHECKED_IN', ?, ?)")) {
            ash.setInt(1, appointmentId);
            ash.setString(2, oldStatus);
            ash.setInt(3, actorUserId);
            ash.setString(4, "Checked in via " + method);
            ash.executeUpdate();
        }

        logInAppNotification(conn, patUserId, "QR_CHECKIN_SUCCESS",
                "Checked In (" + apptCode + " / " + tokCode + ")",
                "Checked in for " + docName + " (" + apptDate + " " + timeSlot + "). Live queue updated.",
                "docslot");

        Map<String, Object> prediction = calculateAndSaveWaitPrediction(conn, appointmentId);
        recalculateDoctorDateQueue(conn, docId, apptDate);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appointmentId", appointmentId);
        out.put("appointmentCode", apptCode);
        out.put("tokenCode", tokCode);
        out.put("patientName", patName);
        out.put("doctorName", docName);
        out.put("priority", priority);
        out.put("status", "CHECKED_IN");
        out.put("checkinMethod", method);
        out.put("checkedInAt", nowTs.toString());
        out.put("prediction", prediction);
        return out;
    }

    public List<Map<String, Object>> listReceptionQueue(LocalDate date) throws SQLException {
        String sql = """
            SELECT a.appointment_id, a.token_number, a.appointment_date, a.time_slot, a.status,
                   a.priority, a.consultation_type, a.checked_in_at,
                   pu.full_name AS patient_name, pu.phone AS patient_phone,
                   du.full_name AS doctor_name, d.specialization, d.live_status AS doctor_status,
                   qr.is_used AS qr_used, qr.checkin_method
            FROM appointments a
            JOIN patients p ON a.patient_id = p.patient_id
            JOIN users pu ON p.user_id = pu.user_id
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            LEFT JOIN appointment_qr qr ON a.appointment_id = qr.appointment_id
            WHERE a.appointment_date = ?
            ORDER BY FIELD(a.status,'CHECKED_IN','CONFIRMED','WAITING','IN_CONSULTATION','COMPLETED','CANCELLED','NO_SHOW'),
                     FIELD(a.priority,'URGENT','FOLLOW_UP','NORMAL'), a.token_number ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDate(1, java.sql.Date.valueOf(date));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int apptId = rs.getInt("appointment_id");
                    Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("appointmentId", apptId);
                    m.put("appointmentCode", AppointmentDAO.formatAppCode(apptId));
                    m.put("tokenCode", AppointmentDAO.formatTokenCode(tok));
                    m.put("appointmentDate", rs.getDate("appointment_date").toString());
                    m.put("timeSlot", rs.getString("time_slot"));
                    m.put("status", rs.getString("status"));
                    m.put("priority", rs.getString("priority"));
                    m.put("consultationType", rs.getString("consultation_type"));
                    m.put("checkedInAt", rs.getTimestamp("checked_in_at") != null ? rs.getTimestamp("checked_in_at").toString() : null);
                    m.put("patientName", rs.getString("patient_name"));
                    m.put("patientPhone", rs.getString("patient_phone"));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("doctorStatus", rs.getString("doctor_status"));
                    m.put("qrUsed", rs.getBoolean("qr_used"));
                    m.put("checkinMethod", rs.getString("checkin_method"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    /* =========================================================================
       3. SMART QUEUE DELAY COMPENSATION (Admin-Configurable & Late-Arrival Fair)
       ========================================================================= */

    public Map<String, Object> getCompensationPolicy() throws SQLException {
        String sql = "SELECT * FROM delay_compensation_policy WHERE policy_id = 1 LIMIT 1";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                Map<String, Object> def = new LinkedHashMap<>();
                def.put("isEnabled", true);
                def.put("delayThresholdMinutes", 30);
                def.put("compensationAmount", 50.0);
                def.put("compensationType", "SERVICE_CREDIT");
                def.put("maxPerAppointment", 1);
                return def;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("isEnabled", rs.getBoolean("is_enabled"));
            m.put("delayThresholdMinutes", rs.getInt("delay_threshold_minutes"));
            m.put("compensationAmount", rs.getDouble("compensation_amount"));
            m.put("compensationType", rs.getString("compensation_type"));
            m.put("maxPerAppointment", rs.getInt("max_per_appointment"));
            m.put("updatedAt", rs.getTimestamp("updated_at") != null ? rs.getTimestamp("updated_at").toString() : null);
            return m;
        }
    }

    public Map<String, Object> updateCompensationPolicy(boolean enabled, int thresholdMins, double amount,
                                                      String compType, int maxPerAppt, int adminUserId) throws SQLException {
        if (thresholdMins < 5 || thresholdMins > 240) {
            throw new IllegalArgumentException("Delay threshold must be between 5 and 240 minutes.");
        }
        if (amount < 0 || amount > 1000) {
            throw new IllegalArgumentException("Compensation amount must be between ₹0 and ₹1000.");
        }
        String sql = """
            INSERT INTO delay_compensation_policy
                (policy_id, is_enabled, delay_threshold_minutes, compensation_amount, compensation_type, max_per_appointment, updated_by_user_id)
            VALUES (1, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                is_enabled = VALUES(is_enabled),
                delay_threshold_minutes = VALUES(delay_threshold_minutes),
                compensation_amount = VALUES(compensation_amount),
                compensation_type = VALUES(compensation_type),
                max_per_appointment = VALUES(max_per_appointment),
                updated_by_user_id = VALUES(updated_by_user_id)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBoolean(1, enabled);
            ps.setInt(2, thresholdMins);
            ps.setDouble(3, amount);
            ps.setString(4, compType != null && !compType.isBlank() ? compType.trim().toUpperCase() : "SERVICE_CREDIT");
            ps.setInt(5, Math.max(1, maxPerAppt));
            ps.setInt(6, adminUserId);
            ps.executeUpdate();
        }
        return getCompensationPolicy();
    }

    public Map<String, Object> evaluateDelayCompensationInTx(Connection conn, int appointmentId, Timestamp actualStartTs) throws SQLException {
        // Prevent duplicate evaluation/compensation
        try (PreparedStatement chk = conn.prepareStatement("SELECT compensation_id FROM delay_compensation WHERE appointment_id = ? FOR UPDATE")) {
            chk.setInt(1, appointmentId);
            try (ResultSet rs = chk.executeQuery()) {
                if (rs.next()) return null;
            }
        }

        String apptSql = """
            SELECT a.patient_id, a.doctor_id, a.appointment_date, a.time_slot, a.status, a.checked_in_at,
                   p.user_id AS pat_user_id, du.full_name AS doctor_name
            FROM appointments a
            JOIN patients p ON a.patient_id = p.patient_id
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE a.appointment_id = ?
            """;
        int patId, docId, patUserId;
        LocalDate apptDate;
        String timeSlot, status, docName;
        Timestamp checkedInTs;
        try (PreparedStatement ps = conn.prepareStatement(apptSql)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                patId = rs.getInt("patient_id");
                docId = rs.getInt("doctor_id");
                patUserId = rs.getInt("pat_user_id");
                apptDate = rs.getDate("appointment_date").toLocalDate();
                timeSlot = rs.getString("time_slot");
                status = rs.getString("status");
                checkedInTs = rs.getTimestamp("checked_in_at");
                docName = rs.getString("doctor_name");
            }
        }

        boolean enabled = true;
        int threshold = 30;
        double benefitAmount = 50.0;
        String benefitType = "SERVICE_CREDIT";
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM delay_compensation_policy WHERE policy_id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                enabled = rs.getBoolean("is_enabled");
                threshold = rs.getInt("delay_threshold_minutes");
                benefitAmount = rs.getDouble("compensation_amount");
                benefitType = rs.getString("compensation_type");
            }
        }

        LocalDateTime scheduledDt = LocalDateTime.of(apptDate, LocalTime.parse(timeSlot.substring(0, 5)));
        LocalDateTime actualStartDt = actualStartTs.toLocalDateTime();
        LocalDateTime checkinDt = checkedInTs != null ? checkedInTs.toLocalDateTime() : null;

        // Baseline: exclude time prior to check-in if patient arrived late!
        LocalDateTime effectiveBaseline = (checkinDt != null && checkinDt.isAfter(scheduledDt)) ? checkinDt : scheduledDt;
        long verifiedDelay = Math.max(0, ChronoUnit.MINUTES.between(effectiveBaseline, actualStartDt));

        String compStatus;
        String decisionReason;
        double issuedAmt = 0.0;

        if (!enabled) {
            compStatus = "REJECTED";
            decisionReason = "Delay compensation program is currently disabled by Admin.";
        } else if ("CANCELLED".equals(status) || "NO_SHOW".equals(status)) {
            compStatus = "REJECTED";
            decisionReason = "Cancelled and No-Show appointments are ineligible for delay compensation.";
        } else if (verifiedDelay < threshold) {
            compStatus = "REJECTED";
            if (checkinDt != null && checkinDt.isAfter(scheduledDt)) {
                decisionReason = String.format("Late patient arrival excluded: verified wait after check-in was %d mins (threshold %d mins).", verifiedDelay, threshold);
            } else {
                decisionReason = String.format("Verified delay %d mins did not reach %d min threshold.", verifiedDelay, threshold);
            }
        } else {
            compStatus = "ISSUED";
            issuedAmt = benefitAmount;
            decisionReason = String.format("Verified delay of %d mins exceeded %d min threshold; ₹%.0f %s issued (demo service credit).",
                    verifiedDelay, threshold, issuedAmt, benefitType);
        }

        String compCode = "MC-CMP-" + String.format("%04d", appointmentId) + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        String insSql = """
            INSERT INTO delay_compensation
                (compensation_code, appointment_id, patient_id, doctor_id, scheduled_time, checkin_time, actual_start_time,
                 verified_delay_minutes, threshold_minutes, benefit_amount, benefit_type, status, decision_reason)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        try (PreparedStatement ps = conn.prepareStatement(insSql)) {
            ps.setString(1, compCode);
            ps.setInt(2, appointmentId);
            ps.setInt(3, patId);
            ps.setInt(4, docId);
            ps.setTimestamp(5, Timestamp.valueOf(scheduledDt));
            if (checkedInTs != null) ps.setTimestamp(6, checkedInTs); else ps.setNull(6, Types.TIMESTAMP);
            ps.setTimestamp(7, actualStartTs);
            ps.setInt(8, (int) verifiedDelay);
            ps.setInt(9, threshold);
            ps.setDouble(10, issuedAmt);
            ps.setString(11, benefitType);
            ps.setString(12, compStatus);
            ps.setString(13, decisionReason);
            ps.executeUpdate();
        }

        if ("ISSUED".equals(compStatus)) {
            logInAppNotification(conn, patUserId, "DELAY_COMPENSATION_ISSUED",
                    "Queue Delay Service Credit Issued (₹" + String.format("%.0f", issuedAmt) + ")",
                    "Verified " + verifiedDelay + "-min delay for " + docName + ". Service credit " + compCode + " added to your account.",
                    "docslot");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("compensationCode", compCode);
        out.put("appointmentId", appointmentId);
        out.put("verifiedDelayMinutes", (int) verifiedDelay);
        out.put("thresholdMinutes", threshold);
        out.put("benefitAmount", issuedAmt);
        out.put("benefitType", benefitType);
        out.put("status", compStatus);
        out.put("decisionReason", decisionReason);
        return out;
    }

    public List<Map<String, Object>> listCompensationsForPatient(int patientId) throws SQLException {
        return queryCompensations("WHERE dc.patient_id = ? ORDER BY dc.evaluated_at DESC", patientId);
    }

    public List<Map<String, Object>> listAllCompensations() throws SQLException {
        return queryCompensations("ORDER BY dc.evaluated_at DESC LIMIT 100", null);
    }

    private List<Map<String, Object>> queryCompensations(String whereOrder, Integer patientId) throws SQLException {
        String sql = """
            SELECT dc.*, pu.full_name AS patient_name, du.full_name AS doctor_name,
                   d.specialization, a.token_number, a.appointment_date, a.time_slot
            FROM delay_compensation dc
            JOIN patients p ON dc.patient_id = p.patient_id
            JOIN users pu ON p.user_id = pu.user_id
            JOIN doctors d ON dc.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            JOIN appointments a ON dc.appointment_id = a.appointment_id
            """ + " " + whereOrder;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            if (patientId != null) ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int apptId = rs.getInt("appointment_id");
                    Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("compensationId", rs.getInt("compensation_id"));
                    m.put("compensationCode", rs.getString("compensation_code"));
                    m.put("appointmentId", apptId);
                    m.put("appointmentCode", AppointmentDAO.formatAppCode(apptId));
                    m.put("tokenCode", AppointmentDAO.formatTokenCode(tok));
                    m.put("patientName", rs.getString("patient_name"));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("scheduledTime", rs.getTimestamp("scheduled_time").toString());
                    m.put("checkinTime", rs.getTimestamp("checkin_time") != null ? rs.getTimestamp("checkin_time").toString() : null);
                    m.put("actualStartTime", rs.getTimestamp("actual_start_time") != null ? rs.getTimestamp("actual_start_time").toString() : null);
                    m.put("verifiedDelayMinutes", rs.getInt("verified_delay_minutes"));
                    m.put("thresholdMinutes", rs.getInt("threshold_minutes"));
                    m.put("benefitAmount", rs.getDouble("benefit_amount"));
                    m.put("benefitType", rs.getString("benefit_type"));
                    m.put("status", rs.getString("status"));
                    m.put("decisionReason", rs.getString("decision_reason"));
                    m.put("evaluatedAt", rs.getTimestamp("evaluated_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public static void logInAppNotification(Connection conn, int userId, String type, String title, String message, String module) throws SQLException {
        int notifId = 0;
        String insNotif = "INSERT INTO notifications (user_id, type, title, message, is_read, reference_module) VALUES (?, ?, ?, ?, FALSE, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insNotif, Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, userId);
            ps.setString(2, type);
            ps.setString(3, title);
            ps.setString(4, message);
            ps.setString(5, module);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) notifId = keys.getInt(1);
            }
        }
        String insLog = "INSERT INTO notification_logs (user_id, notification_id, channel, event_type, summary) VALUES (?, ?, 'IN_APP', ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insLog)) {
            ps.setInt(1, userId);
            if (notifId > 0) ps.setInt(2, notifId); else ps.setNull(2, Types.INTEGER);
            ps.setString(3, type);
            ps.setString(4, title);
            ps.executeUpdate();
        }
    }
}
