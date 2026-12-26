package com.medicare.dao;

import com.medicare.config.DBConfig;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * DAO + Encrypted WebRTC Signaling Store for MediCare DocSlot Secure Video Consultation Module.
 * Supports:
 * - Room lifecycle: SCHEDULED -> ROOM_CREATED -> WAITING / DOCTOR_JOINED / PATIENT_JOINED -> IN_PROGRESS -> COMPLETED | CANCELLED | EXPIRED | FAILED
 * - Short-lived HMAC room access tokens bound to DB token_version (immediately invalidated on end/cancel/expire/fail)
 * - Informed consent & explicit NO-recording compliance
 * - Joining-window enforcement & per-user join rate limiting
 * - Server-side STUN/TURN configuration (secrets read only from server environment/properties)
 * - Auditable Digital Prescriptions linked to HealthCard (create & edit with file sanitization)
 */
public class VideoConsultationDAO {
    private static final byte[] SERVER_ROOM_SECRET = new byte[32];
    static {
        new SecureRandom().nextBytes(SERVER_ROOM_SECRET);
    }

    private static final Set<String> DANGEROUS_EXTS = Set.of(
            "exe", "bat", "cmd", "sh", "ps1", "js", "vbs", "jar", "jsp", "php", "asp", "aspx", "msi", "com", "dll", "scr", "hta"
    );
    private static final Set<String> ALLOWED_RX_EXTS = Set.of("pdf", "png", "jpg", "jpeg", "txt");

    public static class SignalMessage {
        public long seq;
        public int fromUserId;
        public String fromRole;
        public String type;
        public Object payload;
        public long timestamp;
    }

    private static final ConcurrentHashMap<Integer, List<SignalMessage>> SIGNAL_ROOMS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Deque<Long>> JOIN_RATE_LIMIT = new ConcurrentHashMap<>();
    private static final AtomicLong SEQ_GEN = new AtomicLong(1);

    private void enforceJoinRateLimit(int userId) {
        long now = System.currentTimeMillis();
        long cutoff = now - (5 * 60 * 1000L);
        Deque<Long> q = JOIN_RATE_LIMIT.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
            if (q.size() >= 30) {
                throw new IllegalStateException("Rate limit exceeded for video room access. Please wait a minute and retry.");
            }
            q.addLast(now);
        }
    }

    public void createRoomInTx(Connection conn, int appointmentId, int doctorId, int patientId,
                               LocalDate apptDate, String timeSlot) throws SQLException {
        String roomRef = "MC-ROOM-" + String.format("%04d", appointmentId) + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        LocalDateTime sched = LocalDateTime.of(apptDate, LocalTime.parse(timeSlot.substring(0, 5)));
        Map<String, Object> cfg = loadVideoConfig(conn, false);
        int expMins = (Integer) cfg.getOrDefault("sessionExpiryMinutes", 90);
        LocalDateTime expAt = sched.plusMinutes(expMins);

        String sql = """
            INSERT INTO video_consultations
                (appointment_id, doctor_id, patient_id, meeting_reference, consultation_status, scheduled_start_time, expires_at, token_version)
            VALUES (?, ?, ?, ?, 'ROOM_CREATED', ?, ?, 1)
            ON DUPLICATE KEY UPDATE
                scheduled_start_time = VALUES(scheduled_start_time),
                expires_at = VALUES(expires_at)
            """;
        int consultationId = 0;
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, appointmentId);
            ps.setInt(2, doctorId);
            ps.setInt(3, patientId);
            ps.setString(4, roomRef);
            ps.setTimestamp(5, Timestamp.valueOf(sched));
            ps.setTimestamp(6, Timestamp.valueOf(expAt));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) consultationId = keys.getInt(1);
            }
        }
        logAuditInTx(conn, consultationId > 0 ? consultationId : null, appointmentId, null, "SYSTEM",
                "ROOM_CREATED", null, "ROOM_CREATED",
                "Secure video room created (expires " + expAt.toString().replace('T', ' ') + " IST).", null);
    }

    public String issueRoomAccessToken(int appointmentId, int userId, String role) {
        return issueRoomAccessToken(appointmentId, userId, role, 1);
    }

    public String issueRoomAccessToken(int appointmentId, int userId, String role, int tokenVersion) {
        long exp = System.currentTimeMillis() + (15 * 60 * 1000L);
        String body = appointmentId + ":" + userId + ":" + role + ":" + tokenVersion + ":" + exp;
        String sig = hmacHex(body);
        return Base64.getUrlEncoder().withoutPadding().encodeToString((body + ":" + sig).getBytes(StandardCharsets.UTF_8));
    }

    public boolean verifyRoomAccessToken(String token, int appointmentId, int userId, String role) {
        if (token == null || token.isBlank()) return false;
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            String[] parts = decoded.split(":");
            if (parts.length != 6) return false;
            int tokAppt = Integer.parseInt(parts[0]);
            int tokUser = Integer.parseInt(parts[1]);
            String tokRole = parts[2];
            int tokVer = Integer.parseInt(parts[3]);
            long exp = Long.parseLong(parts[4]);
            String sig = parts[5];
            if (tokAppt != appointmentId || tokUser != userId || !tokRole.equals(role)) return false;
            if (System.currentTimeMillis() > exp) return false;
            String expected = hmacHex(parts[0] + ":" + parts[1] + ":" + parts[2] + ":" + parts[3] + ":" + parts[4]);
            if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), sig.getBytes(StandardCharsets.UTF_8))) {
                return false;
            }
            try (Connection conn = DBConfig.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT token_version, consultation_status FROM video_consultations WHERE appointment_id = ?")) {
                ps.setInt(1, appointmentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return false;
                    int dbVer = rs.getInt("token_version");
                    String st = rs.getString("consultation_status");
                    if (tokVer != dbVer) return false;
                    if ("CANCELLED".equals(st) || "COMPLETED".equals(st) || "EXPIRED".equals(st) || "FAILED".equals(st)) {
                        return false;
                    }
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public Map<String, Object> acceptConsent(int appointmentId, int patientUserId, String ipAddress) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, patientUserId, "PATIENT", true);
                String apptStatus = String.valueOf(room.get("appointmentStatus"));
                if ("CANCELLED".equals(apptStatus) || "NO_SHOW".equals(apptStatus) || "COMPLETED".equals(apptStatus)) {
                    throw new IllegalStateException("Cannot record consent for appointment in status " + apptStatus + ".");
                }
                Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE video_consultations SET patient_consent_accepted = TRUE, patient_consent_at = COALESCE(patient_consent_at, ?) WHERE appointment_id = ?")) {
                    upd.setTimestamp(1, nowTs);
                    upd.setInt(2, appointmentId);
                    upd.executeUpdate();
                }
                logAuditInTx(conn, (Integer) room.get("consultationId"), appointmentId, patientUserId, "PATIENT",
                        "CONSENT_ACCEPTED", String.valueOf(room.get("consultationStatus")), String.valueOf(room.get("consultationStatus")),
                        "Patient accepted audio/video communication, privacy & no-automatic-recording policy.", ipAddress);
                Map<String, Object> refreshed = loadAndAuthorizeRoom(conn, appointmentId, patientUserId, "PATIENT", false);
                conn.commit();
                return refreshed;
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

    public Map<String, Object> enterRoom(int appointmentId, int userId, String role, boolean patientWaiting) throws SQLException {
        return enterRoom(appointmentId, userId, role, patientWaiting, null);
    }

    public Map<String, Object> enterRoom(int appointmentId, int userId, String role, boolean patientWaiting, String ipAddress) throws SQLException {
        enforceJoinRateLimit(userId);
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> cfg = loadVideoConfig(conn, true);
                if (!Boolean.TRUE.equals(cfg.get("videoServiceEnabled"))) {
                    throw new IllegalStateException("Video consultation service is temporarily disabled by Hospital Admin.");
                }
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, userId, role, true);
                Integer consultId = (Integer) room.get("consultationId");
                String apptStatus = String.valueOf(room.get("appointmentStatus"));
                String curVcStatus = String.valueOf(room.get("consultationStatus"));

                if ("CANCELLED".equals(apptStatus) || "NO_SHOW".equals(apptStatus) || "CANCELLED".equals(curVcStatus)) {
                    logAuditInTx(conn, consultId, appointmentId, userId, role, "ACCESS_REJECTED", curVcStatus, curVcStatus, "Attempted join on cancelled appointment.", ipAddress);
                    conn.commit();
                    throw new IllegalStateException("Video consultation rejected: appointment is " + apptStatus + ".");
                }
                if ("COMPLETED".equals(apptStatus) || "COMPLETED".equals(curVcStatus)) {
                    throw new IllegalStateException("This video consultation has already been completed.");
                }
                if ("EXPIRED".equals(curVcStatus)) {
                    throw new IllegalStateException("Video room expired and credentials have been invalidated.");
                }
                if ("FAILED".equals(curVcStatus)) {
                    throw new IllegalStateException("Previous video consultation session failed. Rebook or contact clinic support.");
                }

                LocalDateTime now = AppointmentDAO.nowIst();
                LocalDateTime schedDt = LocalDateTime.parse(String.valueOf(room.get("scheduledStartTime")).replace(' ', 'T').substring(0, 19));
                int beforeMins = (Integer) cfg.getOrDefault("joinWindowBeforeMinutes", 15);
                int expMins = (Integer) cfg.getOrDefault("sessionExpiryMinutes", 90);
                LocalDateTime expDt = room.get("expiresAt") != null
                        ? LocalDateTime.parse(String.valueOf(room.get("expiresAt")).replace(' ', 'T').substring(0, 19))
                        : schedDt.plusMinutes(expMins);

                if (now.isAfter(expDt)) {
                    try (PreparedStatement exp = conn.prepareStatement(
                            "UPDATE video_consultations SET consultation_status = 'EXPIRED', token_version = token_version + 1 WHERE appointment_id = ?")) {
                        exp.setInt(1, appointmentId);
                        exp.executeUpdate();
                    }
                    logAuditInTx(conn, consultId, appointmentId, userId, role, "SESSION_EXPIRED", curVcStatus, "EXPIRED", "Room window elapsed at " + expDt, ipAddress);
                    conn.commit();
                    throw new IllegalStateException("Video room expired: scheduled consultation window elapsed.");
                }

                Timestamp nowTs = Timestamp.valueOf(now);
                String nextStatus = curVcStatus;

                if ("PATIENT".equals(role)) {
                    LocalDateTime windowOpen = schedDt.minusMinutes(beforeMins);
                    if (now.isBefore(windowOpen)) {
                        throw new IllegalStateException("Joining window opens " + beforeMins + " minutes before your scheduled slot (" +
                                windowOpen.toString().replace('T', ' ').substring(0, 16) + "). You may complete Device Check now.");
                    }
                    boolean reqConsent = Boolean.TRUE.equals(cfg.get("requirePatientConsent"));
                    if (reqConsent && !Boolean.TRUE.equals(room.get("patientConsentAccepted"))) {
                        throw new IllegalStateException("CONSENT_REQUIRED: Please review and accept the Video Consultation informed consent policy before joining.");
                    }
                    if (patientWaiting) {
                        boolean docHere = Boolean.TRUE.equals(room.get("doctorJoined"));
                        nextStatus = "IN_PROGRESS".equals(curVcStatus) ? "IN_PROGRESS" : (docHere ? "PATIENT_JOINED" : "WAITING");
                        try (PreparedStatement upd = conn.prepareStatement(
                                "UPDATE video_consultations SET patient_in_waiting_room = TRUE, patient_joined = TRUE, patient_joined_at = COALESCE(patient_joined_at, ?), consultation_status = ? WHERE appointment_id = ?")) {
                            upd.setTimestamp(1, nowTs);
                            upd.setString(2, nextStatus);
                            upd.setInt(3, appointmentId);
                            upd.executeUpdate();
                        }
                        logAuditInTx(conn, consultId, appointmentId, userId, "PATIENT", "PATIENT_JOINED", curVcStatus, nextStatus,
                                "Patient entered secure waiting room.", ipAddress);
                        if (!docHere) {
                            int docUserId = (Integer) room.get("doctorUserId");
                            SmartQueueDAO.logInAppNotification(conn, docUserId, "VIDEO_PATIENT_WAITING",
                                    "Patient Waiting in Video Room (" + room.get("tokenCode") + ")",
                                    room.get("patientName") + " joined the waiting room for " + room.get("appointmentCode") + ".",
                                    "docslot");
                        }
                    }
                } else if ("DOCTOR".equals(role)) {
                    nextStatus = "IN_PROGRESS".equals(curVcStatus) ? "IN_PROGRESS"
                            : (Boolean.TRUE.equals(room.get("patientJoined")) ? "DOCTOR_JOINED" : "DOCTOR_JOINED");
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE video_consultations SET doctor_joined = TRUE, doctor_joined_at = COALESCE(doctor_joined_at, ?), consultation_status = ? WHERE appointment_id = ?")) {
                        upd.setTimestamp(1, nowTs);
                        upd.setString(2, nextStatus);
                        upd.setInt(3, appointmentId);
                        upd.executeUpdate();
                    }
                    logAuditInTx(conn, consultId, appointmentId, userId, "DOCTOR", "DOCTOR_JOINED", curVcStatus, nextStatus,
                            "Doctor opened secure consultation room.", ipAddress);
                    if (!Boolean.TRUE.equals(room.get("doctorJoined"))) {
                        int patUserId = (Integer) room.get("patientUserId");
                        SmartQueueDAO.logInAppNotification(conn, patUserId, "VIDEO_DOCTOR_JOINED",
                                "Doctor Joined Video Room (" + room.get("appointmentCode") + ")",
                                room.get("doctorName") + " is ready in your video consultation room.",
                                "docslot");
                    }
                }

                Map<String, Object> refreshed = loadAndAuthorizeRoom(conn, appointmentId, userId, role, false);
                int tokenVersion = (Integer) refreshed.getOrDefault("tokenVersion", 1);
                refreshed.put("roomAccessToken", issueRoomAccessToken(appointmentId, userId, role, tokenVersion));
                refreshed.put("iceServers", cfg.get("iceServers"));
                conn.commit();
                return refreshed;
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

    public Map<String, Object> startAndAdmitConsultation(int appointmentId, int doctorUserId) throws SQLException {
        return startAndAdmitConsultation(appointmentId, doctorUserId, null);
    }

    public Map<String, Object> startAndAdmitConsultation(int appointmentId, int doctorUserId, String ipAddress) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> cfg = loadVideoConfig(conn, true);
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, doctorUserId, "DOCTOR", true);
                Integer consultId = (Integer) room.get("consultationId");
                int docId = (Integer) room.get("doctorId");
                int patUserId = (Integer) room.get("patientUserId");
                String apptStatus = String.valueOf(room.get("appointmentStatus"));
                String prevVcStatus = String.valueOf(room.get("consultationStatus"));

                if ("CANCELLED".equals(apptStatus) || "NO_SHOW".equals(apptStatus) || "COMPLETED".equals(apptStatus)
                        || "EXPIRED".equals(prevVcStatus) || "FAILED".equals(prevVcStatus)) {
                    throw new IllegalStateException("Cannot start video consultation: status is " + apptStatus + " / " + prevVcStatus + ".");
                }

                String busySql = """
                    SELECT appointment_id FROM video_consultations
                    WHERE doctor_id = ? AND consultation_status = 'IN_PROGRESS' AND appointment_id <> ?
                    LIMIT 1 FOR UPDATE
                    """;
                try (PreparedStatement bPs = conn.prepareStatement(busySql)) {
                    bPs.setInt(1, docId);
                    bPs.setInt(2, appointmentId);
                    try (ResultSet bRs = bPs.executeQuery()) {
                        if (bRs.next()) {
                            throw new IllegalStateException("Duplicate active video session prevented: finish your ongoing video consultation before starting another.");
                        }
                    }
                }

                Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());
                try (PreparedStatement updVc = conn.prepareStatement(
                        "UPDATE video_consultations SET doctor_joined = TRUE, doctor_joined_at = COALESCE(doctor_joined_at, ?), consultation_status = 'IN_PROGRESS', actual_start_time = COALESCE(actual_start_time, ?) WHERE appointment_id = ?")) {
                    updVc.setTimestamp(1, nowTs);
                    updVc.setTimestamp(2, nowTs);
                    updVc.setInt(3, appointmentId);
                    updVc.executeUpdate();
                }
                try (PreparedStatement updAppt = conn.prepareStatement(
                        "UPDATE appointments SET status = 'IN_CONSULTATION', consultation_started_at = COALESCE(consultation_started_at, ?) WHERE appointment_id = ?")) {
                    updAppt.setTimestamp(1, nowTs);
                    updAppt.setInt(2, appointmentId);
                    updAppt.executeUpdate();
                }
                try (PreparedStatement updQt = conn.prepareStatement(
                        "UPDATE queue_tokens SET queue_status = 'IN_CONSULTATION' WHERE appointment_id = ?")) {
                    updQt.setInt(1, appointmentId);
                    updQt.executeUpdate();
                }

                new SmartQueueDAO().evaluateDelayCompensationInTx(conn, appointmentId, nowTs);
                logAuditInTx(conn, consultId, appointmentId, doctorUserId, "DOCTOR", "CONSULTATION_STARTED", prevVcStatus, "IN_PROGRESS",
                        "Doctor admitted patient and started encrypted consultation.", ipAddress);

                SmartQueueDAO.logInAppNotification(conn, patUserId, "VIDEO_DOCTOR_JOINED",
                        "Video Consultation Started (" + room.get("appointmentCode") + ")",
                        room.get("doctorName") + " admitted you and started your video consultation.",
                        "docslot");

                Map<String, Object> refreshed = loadAndAuthorizeRoom(conn, appointmentId, doctorUserId, "DOCTOR", false);
                int tv = (Integer) refreshed.getOrDefault("tokenVersion", 1);
                refreshed.put("roomAccessToken", issueRoomAccessToken(appointmentId, doctorUserId, "DOCTOR", tv));
                refreshed.put("iceServers", cfg.get("iceServers"));
                conn.commit();
                return refreshed;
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

    public Map<String, Object> endConsultation(int appointmentId, int doctorUserId, String doctorNotes) throws SQLException {
        return endConsultation(appointmentId, doctorUserId, doctorNotes, null);
    }

    public Map<String, Object> endConsultation(int appointmentId, int doctorUserId, String doctorNotes, String ipAddress) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, doctorUserId, "DOCTOR", true);
                Integer consultId = (Integer) room.get("consultationId");
                int docId = (Integer) room.get("doctorId");
                int patId = (Integer) room.get("patientId");
                int patUserId = (Integer) room.get("patientUserId");
                String prevVcStatus = String.valueOf(room.get("consultationStatus"));
                LocalDate apptDate = LocalDate.parse(String.valueOf(room.get("appointmentDate")));

                Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());
                String startStr = room.get("actualStartTime") != null ? String.valueOf(room.get("actualStartTime")) : null;
                Timestamp startTs = startStr != null ? Timestamp.valueOf(startStr.replace("T", " ").substring(0, 19)) : nowTs;
                int durMins = (int) Math.max(1, ChronoUnit.MINUTES.between(startTs.toLocalDateTime(), nowTs.toLocalDateTime()));

                try (PreparedStatement updVc = conn.prepareStatement(
                        "UPDATE video_consultations SET consultation_status = 'COMPLETED', actual_start_time = COALESCE(actual_start_time, ?), actual_end_time = ?, doctor_notes = COALESCE(?, doctor_notes), token_version = token_version + 1 WHERE appointment_id = ?")) {
                    updVc.setTimestamp(1, startTs);
                    updVc.setTimestamp(2, nowTs);
                    updVc.setString(3, doctorNotes);
                    updVc.setInt(4, appointmentId);
                    updVc.executeUpdate();
                }
                try (PreparedStatement updAppt = conn.prepareStatement(
                        "UPDATE appointments SET status = 'COMPLETED', consultation_started_at = COALESCE(consultation_started_at, ?), consultation_ended_at = ?, doctor_notes = COALESCE(?, doctor_notes) WHERE appointment_id = ?")) {
                    updAppt.setTimestamp(1, startTs);
                    updAppt.setTimestamp(2, nowTs);
                    updAppt.setString(3, doctorNotes);
                    updAppt.setInt(4, appointmentId);
                    updAppt.executeUpdate();
                }
                try (PreparedStatement updQt = conn.prepareStatement(
                        "UPDATE queue_tokens SET queue_status = 'COMPLETED' WHERE appointment_id = ?")) {
                    updQt.setInt(1, appointmentId);
                    updQt.executeUpdate();
                }

                String insLog = """
                    INSERT INTO consultation_logs (appointment_id, doctor_id, patient_id, actual_duration_minutes, notes, started_at, ended_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        actual_duration_minutes = VALUES(actual_duration_minutes),
                        notes = COALESCE(VALUES(notes), notes),
                        ended_at = VALUES(ended_at)
                    """;
                try (PreparedStatement lPs = conn.prepareStatement(insLog)) {
                    lPs.setInt(1, appointmentId);
                    lPs.setInt(2, docId);
                    lPs.setInt(3, patId);
                    lPs.setInt(4, durMins);
                    lPs.setString(5, doctorNotes);
                    lPs.setTimestamp(6, startTs);
                    lPs.setTimestamp(7, nowTs);
                    lPs.executeUpdate();
                }

                logAuditInTx(conn, consultId, appointmentId, doctorUserId, "DOCTOR", "CONSULTATION_COMPLETED", prevVcStatus, "COMPLETED",
                        "Session concluded (" + durMins + " mins); room access credentials invalidated & prescription enabled.", ipAddress);

                SmartQueueDAO.logInAppNotification(conn, patUserId, "VIDEO_COMPLETED",
                        "Video Consultation Completed (" + room.get("appointmentCode") + ")",
                        "Your video consultation with " + room.get("doctorName") + " completed (" + durMins + " mins). View prescriptions in HealthCard.",
                        "docslot");

                new SmartQueueDAO().recalculateDoctorDateQueue(conn, docId, apptDate);
                Map<String, Object> refreshed = loadAndAuthorizeRoom(conn, appointmentId, doctorUserId, "DOCTOR", false);
                conn.commit();

                SIGNAL_ROOMS.remove(appointmentId);
                return refreshed;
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

    public Map<String, Object> markFailedConsultation(int appointmentId, int userId, String role, String reason, String ipAddress) throws SQLException {
        String safeReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Technical or media connectivity interruption";
        if (safeReason.length() > 240) safeReason = safeReason.substring(0, 240);
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, userId, role, true);
                Integer consultId = (Integer) room.get("consultationId");
                String prevVcStatus = String.valueOf(room.get("consultationStatus"));
                if ("COMPLETED".equals(prevVcStatus) || "CANCELLED".equals(prevVcStatus)) {
                    throw new IllegalStateException("Cannot mark failed: session is already " + prevVcStatus + ".");
                }
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE video_consultations SET consultation_status = 'FAILED', failure_reason = ?, token_version = token_version + 1 WHERE appointment_id = ?")) {
                    upd.setString(1, safeReason);
                    upd.setInt(2, appointmentId);
                    upd.executeUpdate();
                }
                logAuditInTx(conn, consultId, appointmentId, userId, role, "SESSION_FAILED", prevVcStatus, "FAILED",
                        "Session failed (not marked completed): " + safeReason, ipAddress);
                Map<String, Object> refreshed = loadAndAuthorizeRoom(conn, appointmentId, userId, role, false);
                conn.commit();
                SIGNAL_ROOMS.remove(appointmentId);
                return refreshed;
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

    public void postSignal(int appointmentId, int userId, String role, String roomToken, String type, Object payload) throws SQLException {
        if (!verifyRoomAccessToken(roomToken, appointmentId, userId, role)) {
            throw new SecurityException("Invalid or invalidated room access credential.");
        }
        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, userId, role, false);
            String st = String.valueOf(room.get("appointmentStatus"));
            String vcSt = String.valueOf(room.get("consultationStatus"));
            if ("CANCELLED".equals(st) || "NO_SHOW".equals(st) || "COMPLETED".equals(vcSt) || "FAILED".equals(vcSt) || "EXPIRED".equals(vcSt)) {
                throw new IllegalStateException("Cannot signal inactive or terminated consultation (" + vcSt + ").");
            }
        }
        List<SignalMessage> buf = SIGNAL_ROOMS.computeIfAbsent(appointmentId, k -> Collections.synchronizedList(new ArrayList<>()));
        SignalMessage msg = new SignalMessage();
        msg.seq = SEQ_GEN.getAndIncrement();
        msg.fromUserId = userId;
        msg.fromRole = role;
        msg.type = type;
        msg.payload = payload;
        msg.timestamp = System.currentTimeMillis();
        synchronized (buf) {
            buf.add(msg);
            if (buf.size() > 200) {
                buf.subList(0, buf.size() - 200).clear();
            }
        }
    }

    public Map<String, Object> pollRoomState(int appointmentId, int userId, String role, long sinceSeq) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, userId, role, false);
            List<SignalMessage> buf = SIGNAL_ROOMS.get(appointmentId);
            List<SignalMessage> peerSignals = new ArrayList<>();
            long maxSeq = sinceSeq;
            if (buf != null) {
                synchronized (buf) {
                    for (SignalMessage m : buf) {
                        if (m.seq > sinceSeq) {
                            if (m.seq > maxSeq) maxSeq = m.seq;
                            if (m.fromUserId != userId) {
                                peerSignals.add(m);
                            }
                        }
                    }
                }
            }
            room.put("signals", peerSignals);
            room.put("lastSeq", maxSeq);
            return room;
        }
    }

    public Map<String, Object> createDigitalPrescription(int appointmentId, int doctorUserId,
                                                         String diagnosisNotes, String medicationsSummary,
                                                         String clinicalAdvice, String customFileName,
                                                         byte[] uploadedBytes) throws SQLException, IOException {
        return createDigitalPrescription(appointmentId, doctorUserId, diagnosisNotes, medicationsSummary,
                null, null, null, clinicalAdvice, true, customFileName, uploadedBytes, null);
    }

    public Map<String, Object> createDigitalPrescription(int appointmentId, int doctorUserId,
                                                         String diagnosisNotes, String medicationsSummary,
                                                         String dosageInstructions, String durationText, String followUpDateStr,
                                                         String clinicalAdvice, boolean doctorConfirmed,
                                                         String customFileName, byte[] uploadedBytes, String ipAddress) throws SQLException, IOException {
        if (!doctorConfirmed) {
            throw new IllegalArgumentException("Doctor review confirmation is required before issuing a prescription.");
        }
        if (medicationsSummary == null || medicationsSummary.isBlank()) {
            throw new IllegalArgumentException("Medications summary / prescription details are required.");
        }

        String ext = validateAndResolveExt(customFileName, uploadedBytes != null && uploadedBytes.length > 0);
        java.sql.Date followUpSqlDate = null;
        if (followUpDateStr != null && !followUpDateStr.isBlank()) {
            followUpSqlDate = java.sql.Date.valueOf(LocalDate.parse(followUpDateStr.trim()));
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, doctorUserId, "DOCTOR", false);
                int patId = (Integer) room.get("patientId");
                int docId = (Integer) room.get("doctorId");
                int patUserId = (Integer) room.get("patientUserId");
                Integer consultId = room.get("consultationId") != null ? (Integer) room.get("consultationId") : null;
                String apptCode = String.valueOf(room.get("appointmentCode"));
                String docName = String.valueOf(room.get("doctorName"));
                String patName = String.valueOf(room.get("patientName"));
                String spec = String.valueOf(room.get("specialization"));

                String rxCode = "MC-RX-" + String.format("%04d", appointmentId) + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
                String origFileName = (customFileName != null && !customFileName.isBlank()) ? sanitizeFilename(customFileName) : (rxCode + "_Prescription.txt");
                String storedFileName = "rx_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + "." + ext;

                Path uploadDir = DBConfig.getUploadDirectory();
                Path outPath = uploadDir.resolve(storedFileName);
                byte[] fileBytes;
                String mime;
                if (uploadedBytes != null && uploadedBytes.length > 0) {
                    fileBytes = uploadedBytes;
                    mime = switch (ext) {
                        case "pdf" -> "application/pdf";
                        case "png" -> "image/png";
                        case "jpg", "jpeg" -> "image/jpeg";
                        default -> "text/plain";
                    };
                } else {
                    String content = buildPrescriptionText(rxCode, apptCode, patName, docName, spec,
                            diagnosisNotes, medicationsSummary, dosageInstructions, durationText, followUpDateStr, clinicalAdvice);
                    fileBytes = content.getBytes(StandardCharsets.UTF_8);
                    mime = "text/plain";
                }
                Files.write(outPath, fileBytes);

                String mrSql = """
                    INSERT INTO medical_records
                        (patient_id, uploaded_by_user_id, title, category, record_date, hospital_or_lab,
                         notes, file_name, stored_file_name, file_type, file_size_bytes)
                    VALUES (?, ?, ?, 'PRESCRIPTION', ?, ?, ?, ?, ?, ?, ?)
                    """;
                int medicalRecordId;
                try (PreparedStatement mPs = conn.prepareStatement(mrSql, Statement.RETURN_GENERATED_KEYS)) {
                    mPs.setInt(1, patId);
                    mPs.setInt(2, doctorUserId);
                    mPs.setString(3, "Digital Prescription - " + docName + " (" + rxCode + ")");
                    mPs.setDate(4, java.sql.Date.valueOf(AppointmentDAO.todayIst()));
                    mPs.setString(5, "MediCare DocSlot Video (" + spec + ")");
                    mPs.setString(6, diagnosisNotes);
                    mPs.setString(7, origFileName);
                    mPs.setString(8, storedFileName);
                    mPs.setString(9, mime);
                    mPs.setLong(10, fileBytes.length);
                    mPs.executeUpdate();
                    try (ResultSet keys = mPs.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to create HealthCard record");
                        medicalRecordId = keys.getInt(1);
                    }
                }

                String rxSql = """
                    INSERT INTO prescriptions
                        (prescription_code, appointment_id, consultation_id, patient_id, doctor_id, medical_record_id,
                         diagnosis_notes, medications_summary, dosage_instructions, duration_text, follow_up_date,
                         clinical_advice, doctor_confirmed, file_name, stored_file_name)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE, ?, ?)
                    """;
                int prescriptionId;
                try (PreparedStatement rPs = conn.prepareStatement(rxSql, Statement.RETURN_GENERATED_KEYS)) {
                    rPs.setString(1, rxCode);
                    rPs.setInt(2, appointmentId);
                    if (consultId != null) rPs.setInt(3, consultId); else rPs.setNull(3, Types.INTEGER);
                    rPs.setInt(4, patId);
                    rPs.setInt(5, docId);
                    rPs.setInt(6, medicalRecordId);
                    rPs.setString(7, diagnosisNotes);
                    rPs.setString(8, medicationsSummary.trim());
                    rPs.setString(9, dosageInstructions);
                    rPs.setString(10, durationText);
                    if (followUpSqlDate != null) rPs.setDate(11, followUpSqlDate); else rPs.setNull(11, Types.DATE);
                    rPs.setString(12, clinicalAdvice);
                    rPs.setString(13, origFileName);
                    rPs.setString(14, storedFileName);
                    rPs.executeUpdate();
                    try (ResultSet keys = rPs.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to save prescription");
                        prescriptionId = keys.getInt(1);
                    }
                }

                logAuditInTx(conn, consultId, appointmentId, doctorUserId, "DOCTOR", "PRESCRIPTION_CREATED",
                        String.valueOf(room.get("consultationStatus")), String.valueOf(room.get("consultationStatus")),
                        "Doctor confirmed digital prescription " + rxCode + " linked to HealthCard record #" + medicalRecordId + ".", ipAddress);

                SmartQueueDAO.logInAppNotification(conn, patUserId, "PRESCRIPTION_ISSUED",
                        "New Digital Prescription (" + rxCode + ")",
                        docName + " issued a verified digital prescription for " + apptCode + ". View & download in HealthCard.",
                        "healthcard");

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("prescriptionId", prescriptionId);
                out.put("prescriptionCode", rxCode);
                out.put("appointmentId", appointmentId);
                out.put("appointmentCode", apptCode);
                out.put("medicalRecordId", medicalRecordId);
                out.put("dosageInstructions", dosageInstructions);
                out.put("durationText", durationText);
                out.put("followUpDate", followUpDateStr);
                out.put("doctorConfirmed", true);
                out.put("fileName", origFileName);
                out.put("downloadUrl", "api/healthcard/download/" + medicalRecordId);
                return out;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                if (e instanceof IOException ie) throw ie;
                if (e instanceof RuntimeException re) throw re;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public Map<String, Object> updateDigitalPrescription(int appointmentId, int doctorUserId, int prescriptionId,
                                                         String diagnosisNotes, String medicationsSummary,
                                                         String dosageInstructions, String durationText, String followUpDateStr,
                                                         String clinicalAdvice, String ipAddress) throws SQLException {
        if (medicationsSummary == null || medicationsSummary.isBlank()) {
            throw new IllegalArgumentException("Medications summary is required.");
        }
        java.sql.Date followUpSqlDate = null;
        if (followUpDateStr != null && !followUpDateStr.isBlank()) {
            followUpSqlDate = java.sql.Date.valueOf(LocalDate.parse(followUpDateStr.trim()));
        }
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Map<String, Object> room = loadAndAuthorizeRoom(conn, appointmentId, doctorUserId, "DOCTOR", false);
                int docId = (Integer) room.get("doctorId");
                String rxCode;
                Integer mrId;
                try (PreparedStatement chk = conn.prepareStatement(
                        "SELECT prescription_code, medical_record_id FROM prescriptions WHERE prescription_id = ? AND appointment_id = ? AND doctor_id = ? FOR UPDATE")) {
                    chk.setInt(1, prescriptionId);
                    chk.setInt(2, appointmentId);
                    chk.setInt(3, docId);
                    try (ResultSet rs = chk.executeQuery()) {
                        if (!rs.next()) throw new SecurityException("Prescription not found for authorized doctor & appointment.");
                        rxCode = rs.getString("prescription_code");
                        mrId = rs.getObject("medical_record_id") != null ? rs.getInt("medical_record_id") : null;
                    }
                }
                String updSql = """
                    UPDATE prescriptions
                    SET diagnosis_notes = ?, medications_summary = ?, dosage_instructions = ?,
                        duration_text = ?, follow_up_date = ?, clinical_advice = ?
                    WHERE prescription_id = ?
                    """;
                try (PreparedStatement upd = conn.prepareStatement(updSql)) {
                    upd.setString(1, diagnosisNotes);
                    upd.setString(2, medicationsSummary.trim());
                    upd.setString(3, dosageInstructions);
                    upd.setString(4, durationText);
                    if (followUpSqlDate != null) upd.setDate(5, followUpSqlDate); else upd.setNull(5, Types.DATE);
                    upd.setString(6, clinicalAdvice);
                    upd.setInt(7, prescriptionId);
                    upd.executeUpdate();
                }
                if (mrId != null) {
                    try (PreparedStatement mrUpd = conn.prepareStatement("UPDATE medical_records SET notes = ? WHERE record_id = ?")) {
                        mrUpd.setString(1, diagnosisNotes);
                        mrUpd.setInt(2, mrId);
                        mrUpd.executeUpdate();
                    }
                }
                logAuditInTx(conn, (Integer) room.get("consultationId"), appointmentId, doctorUserId, "DOCTOR", "PRESCRIPTION_UPDATED",
                        String.valueOf(room.get("consultationStatus")), String.valueOf(room.get("consultationStatus")),
                        "Doctor updated digital prescription " + rxCode + ".", ipAddress);
                conn.commit();
                return listPrescriptionsForAppointment(appointmentId).stream()
                        .filter(p -> ((Integer) p.get("prescriptionId")) == prescriptionId)
                        .findFirst().orElse(Map.of("prescriptionId", prescriptionId, "prescriptionCode", rxCode));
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

    public List<Map<String, Object>> listPrescriptionsForPatient(int patientId) throws SQLException {
        return queryPrescriptions("WHERE rx.patient_id = ? ORDER BY rx.created_at DESC", patientId);
    }

    public List<Map<String, Object>> listPrescriptionsForAppointment(int appointmentId) throws SQLException {
        return queryPrescriptions("WHERE rx.appointment_id = ? ORDER BY rx.created_at DESC", appointmentId);
    }

    public List<Map<String, Object>> listAuditLogsForAppointment(int appointmentId, int userId, String role) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            if (!"ADMIN".equals(role)) {
                loadAndAuthorizeRoom(conn, appointmentId, userId, role, false);
            }
            String sql = """
                SELECT al.*, u.full_name AS actor_name
                FROM consultation_audit_logs al
                LEFT JOIN users u ON al.actor_user_id = u.user_id
                WHERE al.appointment_id = ?
                ORDER BY al.created_at DESC, al.audit_id DESC
                LIMIT 50
                """;
            List<Map<String, Object>> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, appointmentId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("auditId", rs.getInt("audit_id"));
                        m.put("eventType", rs.getString("event_type"));
                        m.put("actorName", rs.getString("actor_name"));
                        m.put("actorRole", rs.getString("actor_role"));
                        m.put("previousStatus", rs.getString("previous_status"));
                        m.put("newStatus", rs.getString("new_status"));
                        m.put("details", rs.getString("details"));
                        m.put("createdAt", rs.getTimestamp("created_at").toString());
                        list.add(m);
                    }
                }
            }
            return list;
        }
    }

    public Map<String, Object> getVideoConfig() throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            return loadVideoConfig(conn, false);
        }
    }

    public Map<String, Object> updateVideoConfig(int joinBeforeMins, int joinAfterMins, int sessionExpiryMins,
                                                 boolean requireConsent, boolean serviceEnabled,
                                                 String stunUrl, String turnUrl, int adminUserId) throws SQLException {
        if (joinBeforeMins < 0 || joinBeforeMins > 1440) {
            throw new IllegalArgumentException("Join window before must be between 0 and 1440 minutes.");
        }
        if (sessionExpiryMins < 15 || sessionExpiryMins > 1440) {
            throw new IllegalArgumentException("Session expiry must be between 15 and 1440 minutes.");
        }
        String cleanStun = (stunUrl != null && !stunUrl.isBlank()) ? stunUrl.trim() : "stun:stun.l.google.com:19302";
        String cleanTurn = (turnUrl != null && !turnUrl.isBlank()) ? turnUrl.trim() : null;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                 UPDATE video_config
                 SET join_window_before_minutes = ?, join_window_after_minutes = ?, session_expiry_minutes = ?,
                     require_patient_consent = ?, video_service_enabled = ?, stun_server_url = ?, turn_server_url = ?,
                     updated_by_user_id = ?
                 WHERE config_id = 1
                 """)) {
            ps.setInt(1, joinBeforeMins);
            ps.setInt(2, joinAfterMins);
            ps.setInt(3, sessionExpiryMins);
            ps.setBoolean(4, requireConsent);
            ps.setBoolean(5, serviceEnabled);
            ps.setString(6, cleanStun);
            if (cleanTurn != null) ps.setString(7, cleanTurn); else ps.setNull(7, Types.VARCHAR);
            ps.setInt(8, adminUserId);
            ps.executeUpdate();
            return loadVideoConfig(conn, false);
        }
    }

    public Map<String, Object> getVideoReports() throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Integer> statusCounts = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT consultation_status, COUNT(*) AS cnt FROM video_consultations GROUP BY consultation_status");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) statusCounts.put(rs.getString("consultation_status"), rs.getInt("cnt"));
            }
            out.put("statusBreakdown", statusCounts);

            List<Map<String, Object>> sessions = new ArrayList<>();
            String sSql = """
                SELECT vc.*, pu.full_name AS patient_name, du.full_name AS doctor_name, d.specialization,
                       a.appointment_date, a.time_slot, a.token_number, a.status AS appointment_status
                FROM video_consultations vc
                JOIN appointments a ON vc.appointment_id = a.appointment_id
                JOIN patients p ON vc.patient_id = p.patient_id
                JOIN users pu ON p.user_id = pu.user_id
                JOIN doctors d ON vc.doctor_id = d.doctor_id
                JOIN users du ON d.user_id = du.user_id
                ORDER BY vc.created_at DESC
                LIMIT 50
                """;
            try (PreparedStatement ps = conn.prepareStatement(sSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    int apptId = rs.getInt("appointment_id");
                    Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                    r.put("consultationId", rs.getInt("consultation_id"));
                    r.put("appointmentId", apptId);
                    r.put("appointmentCode", AppointmentDAO.formatAppCode(apptId));
                    r.put("tokenCode", AppointmentDAO.formatTokenCode(tok));
                    r.put("meetingReference", rs.getString("meeting_reference"));
                    r.put("patientName", rs.getString("patient_name"));
                    r.put("doctorName", rs.getString("doctor_name"));
                    r.put("specialization", rs.getString("specialization"));
                    r.put("appointmentDate", rs.getDate("appointment_date").toString());
                    r.put("timeSlot", rs.getString("time_slot"));
                    r.put("consultationStatus", rs.getString("consultation_status"));
                    r.put("consentAccepted", rs.getBoolean("patient_consent_accepted"));
                    r.put("actualStartTime", rs.getTimestamp("actual_start_time") != null ? rs.getTimestamp("actual_start_time").toString() : null);
                    r.put("actualEndTime", rs.getTimestamp("actual_end_time") != null ? rs.getTimestamp("actual_end_time").toString() : null);
                    r.put("failureReason", rs.getString("failure_reason"));
                    sessions.add(r);
                }
            }
            out.put("recentSessions", sessions);

            List<Map<String, Object>> audits = new ArrayList<>();
            String aSql = """
                SELECT al.*, u.full_name AS actor_name
                FROM consultation_audit_logs al
                LEFT JOIN users u ON al.actor_user_id = u.user_id
                ORDER BY al.created_at DESC, al.audit_id DESC
                LIMIT 50
                """;
            try (PreparedStatement ps = conn.prepareStatement(aSql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> a = new LinkedHashMap<>();
                    a.put("auditId", rs.getInt("audit_id"));
                    a.put("appointmentCode", AppointmentDAO.formatAppCode(rs.getInt("appointment_id")));
                    a.put("eventType", rs.getString("event_type"));
                    a.put("actorName", rs.getString("actor_name"));
                    a.put("actorRole", rs.getString("actor_role"));
                    a.put("previousStatus", rs.getString("previous_status"));
                    a.put("newStatus", rs.getString("new_status"));
                    a.put("details", rs.getString("details"));
                    a.put("createdAt", rs.getTimestamp("created_at").toString());
                    audits.add(a);
                }
            }
            out.put("auditLogs", audits);
        }
        return out;
    }

    public void logAuditInTx(Connection conn, Integer consultationId, int appointmentId, Integer actorUserId, String actorRole,
                               String eventType, String prevStatus, String newStatus, String details, String ipAddress) throws SQLException {
        String sql = """
            INSERT INTO consultation_audit_logs
                (consultation_id, appointment_id, actor_user_id, actor_role, event_type, previous_status, new_status, details, ip_address)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (consultationId != null) ps.setInt(1, consultationId); else ps.setNull(1, Types.INTEGER);
            ps.setInt(2, appointmentId);
            if (actorUserId != null) ps.setInt(3, actorUserId); else ps.setNull(3, Types.INTEGER);
            ps.setString(4, actorRole);
            ps.setString(5, eventType);
            ps.setString(6, prevStatus);
            ps.setString(7, newStatus);
            ps.setString(8, details != null && details.length() > 490 ? details.substring(0, 490) : details);
            ps.setString(9, ipAddress);
            ps.executeUpdate();
        }
    }

    private Map<String, Object> loadVideoConfig(Connection conn, boolean includeTurnCreds) throws SQLException {
        Map<String, Object> cfg = new LinkedHashMap<>();
        int joinBefore = 15, joinAfter = 90, expMins = 90;
        boolean reqConsent = true, enabled = true;
        String stun = DBConfig.getConfig("MEDICARE_STUN_URL", "webrtc.stun.url", "stun:stun.l.google.com:19302");
        String turn = DBConfig.getConfig("MEDICARE_TURN_URL", "webrtc.turn.url", "");

        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM video_config WHERE config_id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                joinBefore = rs.getInt("join_window_before_minutes");
                joinAfter = rs.getInt("join_window_after_minutes");
                expMins = rs.getInt("session_expiry_minutes");
                reqConsent = rs.getBoolean("require_patient_consent");
                enabled = rs.getBoolean("video_service_enabled");
                String dbStun = rs.getString("stun_server_url");
                if (dbStun != null && !dbStun.isBlank()) stun = dbStun;
                String dbTurn = rs.getString("turn_server_url");
                if ((turn == null || turn.isBlank()) && dbTurn != null && !dbTurn.isBlank()) turn = dbTurn;
            }
        }
        String turnUser = DBConfig.getConfig("MEDICARE_TURN_USERNAME", "webrtc.turn.username", "");
        String turnCred = DBConfig.getConfig("MEDICARE_TURN_CREDENTIAL", "webrtc.turn.credential", "");

        cfg.put("joinWindowBeforeMinutes", joinBefore);
        cfg.put("joinWindowAfterMinutes", joinAfter);
        cfg.put("sessionExpiryMinutes", expMins);
        cfg.put("requirePatientConsent", reqConsent);
        cfg.put("videoServiceEnabled", enabled);
        cfg.put("stunServerUrl", stun);
        cfg.put("turnServerUrl", turn);
        cfg.put("turnCredentialsConfigured", !turn.isBlank() && !turnUser.isBlank() && !turnCred.isBlank());
        if (includeTurnCreds) {
            List<Map<String, Object>> ice = new ArrayList<>();
            ice.add(Map.of("urls", stun));
            if (!turn.isBlank()) {
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("urls", turn);
                if (!turnUser.isBlank()) t.put("username", turnUser);
                if (!turnCred.isBlank()) t.put("credential", turnCred);
                ice.add(t);
            }
            cfg.put("iceServers", ice);
        }
        return cfg;
    }

    private List<Map<String, Object>> queryPrescriptions(String whereClause, int param) throws SQLException {
        String sql = """
            SELECT rx.*, du.full_name AS doctor_name, d.specialization, a.appointment_date, a.time_slot, a.token_number
            FROM prescriptions rx
            JOIN doctors d ON rx.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            JOIN appointments a ON rx.appointment_id = a.appointment_id
            """ + " " + whereClause;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int apptId = rs.getInt("appointment_id");
                    Integer mrId = rs.getObject("medical_record_id") != null ? rs.getInt("medical_record_id") : null;
                    Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("prescriptionId", rs.getInt("prescription_id"));
                    m.put("prescriptionCode", rs.getString("prescription_code"));
                    m.put("appointmentId", apptId);
                    m.put("appointmentCode", AppointmentDAO.formatAppCode(apptId));
                    m.put("tokenCode", AppointmentDAO.formatTokenCode(tok));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("appointmentDate", rs.getDate("appointment_date").toString());
                    m.put("timeSlot", rs.getString("time_slot"));
                    m.put("medicalRecordId", mrId);
                    m.put("downloadUrl", mrId != null ? ("api/healthcard/download/" + mrId) : null);
                    m.put("diagnosisNotes", rs.getString("diagnosis_notes"));
                    m.put("medicationsSummary", rs.getString("medications_summary"));
                    m.put("dosageInstructions", rs.getString("dosage_instructions"));
                    m.put("durationText", rs.getString("duration_text"));
                    m.put("followUpDate", rs.getDate("follow_up_date") != null ? rs.getDate("follow_up_date").toString() : null);
                    m.put("clinicalAdvice", rs.getString("clinical_advice"));
                    m.put("doctorConfirmed", rs.getBoolean("doctor_confirmed"));
                    m.put("fileName", rs.getString("file_name"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    private Map<String, Object> loadAndAuthorizeRoom(Connection conn, int appointmentId, int userId, String role, boolean lock) throws SQLException {
        String sql = """
            SELECT a.appointment_id, a.patient_id, a.doctor_id, a.appointment_date, a.time_slot, a.token_number,
                   a.status AS appointment_status, a.consultation_type, a.reason,
                   p.user_id AS patient_user_id, pu.full_name AS patient_name,
                   d.user_id AS doctor_user_id, du.full_name AS doctor_name, d.specialization, d.live_status AS doctor_status, d.delay_minutes,
                   vc.consultation_id, vc.meeting_reference, vc.consultation_status, vc.patient_in_waiting_room,
                   vc.doctor_joined, vc.patient_joined, vc.doctor_joined_at, vc.patient_joined_at,
                   vc.patient_consent_accepted, vc.patient_consent_at, vc.token_version, vc.failure_reason,
                   vc.scheduled_start_time, vc.expires_at, vc.actual_start_time, vc.actual_end_time, vc.doctor_notes
            FROM appointments a
            JOIN patients p ON a.patient_id = p.patient_id
            JOIN users pu ON p.user_id = pu.user_id
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            LEFT JOIN video_consultations vc ON a.appointment_id = vc.appointment_id
            WHERE a.appointment_id = ?
            """ + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, appointmentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("Video appointment not found.");
                }
                if (!"VIDEO".equals(rs.getString("consultation_type"))) {
                    throw new IllegalArgumentException("This appointment is an In-Person clinic visit, not a Video Consultation.");
                }
                int patUserId = rs.getInt("patient_user_id");
                int docUserId = rs.getInt("doctor_user_id");

                if ("PATIENT".equals(role) && userId != patUserId) {
                    throw new SecurityException("Unauthorized: only the assigned patient may access this video room.");
                } else if ("DOCTOR".equals(role) && userId != docUserId) {
                    throw new SecurityException("Unauthorized: only the assigned doctor may access this video room.");
                } else if (!"PATIENT".equals(role) && !"DOCTOR".equals(role)) {
                    throw new SecurityException("Only the assigned doctor and patient can enter the consultation room.");
                }

                if (rs.getObject("consultation_id") == null && lock) {
                    createRoomInTx(conn, appointmentId, rs.getInt("doctor_id"), rs.getInt("patient_id"),
                            rs.getDate("appointment_date").toLocalDate(), rs.getString("time_slot"));
                    return loadAndAuthorizeRoom(conn, appointmentId, userId, role, false);
                }

                Map<String, Object> m = new LinkedHashMap<>();
                Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                m.put("consultationId", rs.getObject("consultation_id"));
                m.put("appointmentId", appointmentId);
                m.put("appointmentCode", AppointmentDAO.formatAppCode(appointmentId));
                m.put("tokenCode", AppointmentDAO.formatTokenCode(tok));
                m.put("patientId", rs.getInt("patient_id"));
                m.put("patientUserId", patUserId);
                m.put("patientName", rs.getString("patient_name"));
                m.put("doctorId", rs.getInt("doctor_id"));
                m.put("doctorUserId", docUserId);
                m.put("doctorName", rs.getString("doctor_name"));
                m.put("specialization", rs.getString("specialization"));
                m.put("doctorStatus", rs.getString("doctor_status"));
                m.put("doctorDelayMinutes", rs.getInt("delay_minutes"));
                m.put("appointmentDate", rs.getDate("appointment_date").toString());
                m.put("timeSlot", rs.getString("time_slot"));
                m.put("appointmentStatus", rs.getString("appointment_status"));
                m.put("reason", rs.getString("reason"));
                m.put("meetingReference", rs.getString("meeting_reference"));
                m.put("consultationStatus", rs.getString("consultation_status"));
                m.put("patientInWaitingRoom", rs.getBoolean("patient_in_waiting_room"));
                m.put("doctorJoined", rs.getBoolean("doctor_joined"));
                m.put("patientJoined", rs.getBoolean("patient_joined"));
                m.put("doctorJoinedAt", rs.getTimestamp("doctor_joined_at") != null ? rs.getTimestamp("doctor_joined_at").toString() : null);
                m.put("patientJoinedAt", rs.getTimestamp("patient_joined_at") != null ? rs.getTimestamp("patient_joined_at").toString() : null);
                m.put("patientConsentAccepted", rs.getBoolean("patient_consent_accepted"));
                m.put("patientConsentAt", rs.getTimestamp("patient_consent_at") != null ? rs.getTimestamp("patient_consent_at").toString() : null);
                m.put("tokenVersion", rs.getInt("token_version"));
                m.put("failureReason", rs.getString("failure_reason"));
                m.put("scheduledStartTime", rs.getTimestamp("scheduled_start_time") != null ? rs.getTimestamp("scheduled_start_time").toString() : null);
                m.put("expiresAt", rs.getTimestamp("expires_at") != null ? rs.getTimestamp("expires_at").toString() : null);
                m.put("actualStartTime", rs.getTimestamp("actual_start_time") != null ? rs.getTimestamp("actual_start_time").toString() : null);
                m.put("actualEndTime", rs.getTimestamp("actual_end_time") != null ? rs.getTimestamp("actual_end_time").toString() : null);
                m.put("doctorNotes", rs.getString("doctor_notes"));
                m.put("recordingDisabledPolicy", true);
                m.put("viewerRole", role);
                return m;
            }
        }
    }

    private static String validateAndResolveExt(String customFileName, boolean hasBytes) {
        if (!hasBytes || customFileName == null || customFileName.isBlank()) {
            return "txt";
        }
        String base = sanitizeFilename(customFileName).toLowerCase();
        for (String bad : DANGEROUS_EXTS) {
            if (base.contains("." + bad + ".") || base.endsWith("." + bad)) {
                throw new IllegalArgumentException("Blocked unsafe file extension (." + bad + "). Upload PDF, PNG, JPG, or TXT only.");
            }
        }
        int dot = base.lastIndexOf('.');
        if (dot <= 0 || dot == base.length() - 1) {
            throw new IllegalArgumentException("Prescription upload must include a valid file extension (.pdf, .png, .jpg, .txt).");
        }
        String ext = base.substring(dot + 1);
        if (!ALLOWED_RX_EXTS.contains(ext)) {
            throw new IllegalArgumentException("Unsupported prescription attachment ." + ext + ". Allowed: PDF, PNG, JPG, JPEG, TXT.");
        }
        return ext;
    }

    private static String sanitizeFilename(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String buildPrescriptionText(String rxCode, String apptCode, String patName, String docName, String spec,
                                                String diagnosis, String meds, String dosage, String duration, String followUp, String advice) {
        return """
            MEDICARE DIGITAL PRESCRIPTION (%s)
            ==================================================
            Appointment ID  : %s
            Issued At (IST) : %s
            Patient         : %s
            Prescribing Dr. : %s (%s)
            --------------------------------------------------
            Clinical Diagnosis / Notes:
            %s

            Medications Summary:
            %s

            Dosage Instructions : %s
            Duration            : %s
            Follow-up Date      : %s

            Clinical Advice:
            %s
            ==================================================
            Electronically confirmed by %s via MediCare DocSlot.
            """.formatted(
                rxCode, apptCode, AppointmentDAO.nowIst().toString().replace('T', ' '),
                patName, docName, spec,
                diagnosis != null && !diagnosis.isBlank() ? diagnosis : "Clinical evaluation completed",
                meds.trim(),
                dosage != null && !dosage.isBlank() ? dosage : "As directed",
                duration != null && !duration.isBlank() ? duration : "As prescribed",
                followUp != null && !followUp.isBlank() ? followUp : "As advised",
                advice != null && !advice.isBlank() ? advice : "Follow dosage schedule in MediTrack.",
                docName
        );
    }

    private static String hmacHex(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SERVER_ROOM_SECRET, "HmacSHA256"));
            byte[] bytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }
}
