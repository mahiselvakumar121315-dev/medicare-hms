package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

/**
 * JDBC DAO for Feature Three: Blood Donor Availability Calendar,
 * Privacy-Preserving Donor Matching, Request Frequency Limits & Abuse Moderation.
 */
public class DonorCalendarDAO {

    public Map<String, Object> getDonorCalendarAndPrefs(int donorId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            // 1. Ensure preferences row exists
            try (PreparedStatement ins = conn.prepareStatement(
                    "INSERT IGNORE INTO donor_preferences (donor_id, preferred_request_area) SELECT donor_id, city FROM donors WHERE donor_id = ?")) {
                ins.setInt(1, donorId);
                ins.executeUpdate();
            }

            // 2. Fetch donor header + disclaimer
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT d.*, u.full_name FROM donors d JOIN users u ON d.user_id = u.user_id WHERE d.donor_id = ?")) {
                ps.setInt(1, donorId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        out.put("donorId", donorId);
                        out.put("fullName", rs.getString("full_name"));
                        out.put("bloodGroup", rs.getString("blood_group"));
                        out.put("city", rs.getString("city"));
                        out.put("availabilityStatus", rs.getString("availability_status"));
                        out.put("consentContactSharing", rs.getBoolean("consent_contact_sharing"));
                        out.put("isMedicallyScreened", rs.getBoolean("is_medically_screened"));
                        out.put("eligibilityDisclaimer", "Availability status does not certify medical eligibility; qualified blood bank screening is always required.");
                    }
                }
            }

            // 3. Calendar entries (today - 7 days forward 60 days)
            List<Map<String, Object>> slots = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT * FROM donor_availability
                    WHERE donor_id = ? AND available_date >= DATE_SUB(CURDATE(), INTERVAL 7 DAY)
                    ORDER BY available_date ASC, start_time ASC
                    """)) {
                ps.setInt(1, donorId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> s = new LinkedHashMap<>();
                        s.put("availabilityId", rs.getInt("availability_id"));
                        s.put("availableDate", rs.getDate("available_date").toString());
                        s.put("startTime", rs.getTime("start_time") != null ? rs.getTime("start_time").toString().substring(0, 5) : null);
                        s.put("endTime", rs.getTime("end_time") != null ? rs.getTime("end_time").toString().substring(0, 5) : null);
                        s.put("status", rs.getString("status"));
                        s.put("note", rs.getString("note"));
                        slots.add(s);
                    }
                }
            }
            out.put("calendar", slots);

            // 4. Donor notification & frequency preferences
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM donor_preferences WHERE donor_id = ?")) {
                ps.setInt(1, donorId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        Map<String, Object> pref = new LinkedHashMap<>();
                        pref.put("requestNotificationsEnabled", rs.getBoolean("request_notifications_enabled"));
                        pref.put("expiryReminderEnabled", rs.getBoolean("expiry_reminder_enabled"));
                        pref.put("preferredRequestArea", rs.getString("preferred_request_area"));
                        pref.put("maxRequestsPerPeriod", rs.getInt("max_requests_per_period"));
                        pref.put("periodDays", rs.getInt("period_days"));
                        out.put("preferences", pref);
                    }
                }
            }

            // 5. Expiry warning reminder check if enabled and last slot expires within 24h
            List<Map<String, Object>> inbox = getDonorRequestInbox(conn, donorId);
            out.put("requestInbox", inbox);
        }
        return out;
    }

    public Map<String, Object> saveAvailabilitySlot(int donorId, LocalDate date, String startStr, String endStr,
                                                    String status, String note) throws SQLException {
        if (date == null || date.isBefore(AppointmentDAO.todayIst())) {
            throw new IllegalArgumentException("Availability date cannot be in the past.");
        }
        String st = status != null ? status.trim().toUpperCase() : "AVAILABLE";
        if (!Set.of("AVAILABLE", "UNAVAILABLE", "TEMPORARILY_UNAVAILABLE", "PAUSED").contains(st)) {
            throw new IllegalArgumentException("Invalid donor availability status.");
        }
        LocalTime startT = (startStr != null && !startStr.isBlank()) ? LocalTime.parse(startStr.trim().substring(0, 5)) : null;
        LocalTime endT = (endStr != null && !endStr.isBlank()) ? LocalTime.parse(endStr.trim().substring(0, 5)) : null;
        if (startT != null && endT != null && !endT.isAfter(startT)) {
            throw new IllegalArgumentException("Availability end time must be after start time.");
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Prevent overlapping/conflicting entries on same date
                String lockSql = "SELECT availability_id, start_time, end_time FROM donor_availability WHERE donor_id = ? AND available_date = ? FOR UPDATE";
                Integer exactId = null;
                try (PreparedStatement ps = conn.prepareStatement(lockSql)) {
                    ps.setInt(1, donorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Time exStartT = rs.getTime("start_time");
                            Time exEndT = rs.getTime("end_time");
                            LocalTime exS = exStartT != null ? exStartT.toLocalTime() : null;
                            LocalTime exE = exEndT != null ? exEndT.toLocalTime() : null;
                            if (Objects.equals(exS, startT)) {
                                exactId = rs.getInt("availability_id");
                            } else if (startT == null || exS == null) {
                                throw new IllegalStateException("Conflicting full-day or time-window entry already exists on " + date + ".");
                            } else if (endT != null && exE != null && startT.isBefore(exE) && endT.isAfter(exS)) {
                                throw new IllegalStateException("Overlapping availability time window on " + date + ".");
                            }
                        }
                    }
                }

                int availId;
                if (exactId != null) {
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE donor_availability SET end_time = ?, status = ?, note = ? WHERE availability_id = ?")) {
                        if (endT != null) upd.setTime(1, Time.valueOf(endT)); else upd.setNull(1, Types.TIME);
                        upd.setString(2, st);
                        upd.setString(3, note);
                        upd.setInt(4, exactId);
                        upd.executeUpdate();
                    }
                    availId = exactId;
                } else {
                    try (PreparedStatement ins = conn.prepareStatement(
                            "INSERT INTO donor_availability (donor_id, available_date, start_time, end_time, status, note) VALUES (?, ?, ?, ?, ?, ?)",
                            Statement.RETURN_GENERATED_KEYS)) {
                        ins.setInt(1, donorId);
                        ins.setDate(2, java.sql.Date.valueOf(date));
                        if (startT != null) ins.setTime(3, Time.valueOf(startT)); else ins.setNull(3, Types.TIME);
                        if (endT != null) ins.setTime(4, Time.valueOf(endT)); else ins.setNull(4, Types.TIME);
                        ins.setString(5, st);
                        ins.setString(6, note);
                        ins.executeUpdate();
                        try (ResultSet keys = ins.getGeneratedKeys()) {
                            if (!keys.next()) throw new SQLException("Failed to save availability slot.");
                            availId = keys.getInt(1);
                        }
                    }
                }

                if (date.equals(AppointmentDAO.todayIst())) {
                    try (PreparedStatement updD = conn.prepareStatement(
                            "UPDATE donors SET availability_status = ? WHERE donor_id = ?")) {
                        updD.setString(1, st);
                        updD.setInt(2, donorId);
                        updD.executeUpdate();
                    }
                }
                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("availabilityId", availId);
                out.put("availableDate", date.toString());
                out.put("startTime", startT != null ? startT.toString() : null);
                out.put("endTime", endT != null ? endT.toString() : null);
                out.put("status", st);
                out.put("note", note);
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

    public boolean deleteAvailabilitySlot(int donorId, int availabilityId) throws SQLException {
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "DELETE FROM donor_availability WHERE availability_id = ? AND donor_id = ?")) {
            ps.setInt(1, availabilityId);
            ps.setInt(2, donorId);
            return ps.executeUpdate() > 0;
        }
    }

    public void updatePreferences(int donorId, boolean reqNotif, boolean expRemind, String area,
                                  int maxReqs, int periodDays, String globalStatus, Boolean withdrawConsent) throws SQLException {
        int safeMax = Math.max(1, Math.min(maxReqs, 20));
        int safeDays = Math.max(1, Math.min(periodDays, 30));
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO donor_preferences (donor_id, request_notifications_enabled, expiry_reminder_enabled, preferred_request_area, max_requests_per_period, period_days)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON DUPLICATE KEY UPDATE
                            request_notifications_enabled = VALUES(request_notifications_enabled),
                            expiry_reminder_enabled = VALUES(expiry_reminder_enabled),
                            preferred_request_area = VALUES(preferred_request_area),
                            max_requests_per_period = VALUES(max_requests_per_period),
                            period_days = VALUES(period_days)
                        """)) {
                    ps.setInt(1, donorId);
                    ps.setBoolean(2, reqNotif);
                    ps.setBoolean(3, expRemind);
                    ps.setString(4, area);
                    ps.setInt(5, safeMax);
                    ps.setInt(6, safeDays);
                    ps.executeUpdate();
                }
                if (globalStatus != null && Set.of("AVAILABLE", "UNAVAILABLE", "TEMPORARILY_UNAVAILABLE", "PAUSED").contains(globalStatus.toUpperCase())) {
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE donors SET availability_status = ? WHERE donor_id = ?")) {
                        ps.setString(1, globalStatus.toUpperCase());
                        ps.setInt(2, donorId);
                        ps.executeUpdate();
                    }
                }
                if (Boolean.TRUE.equals(withdrawConsent)) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE donors SET consent_contact_sharing = FALSE, consent_withdrawn_at = NOW() WHERE donor_id = ?")) {
                        ps.setInt(1, donorId);
                        ps.executeUpdate();
                    }
                }
                conn.commit();
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<Map<String, Object>> findEligibleMatches(String bloodGroup, String city, LocalDate neededDate,
                                                         int viewerUserId, String viewerRole) throws SQLException {
        LocalDate targetDate = neededDate != null ? neededDate : AppointmentDAO.todayIst();
        StringBuilder sb = new StringBuilder("""
            SELECT d.donor_id, d.blood_group, d.city, d.state, d.availability_status,
                   d.consent_contact_sharing, d.is_medically_screened, d.total_donations,
                   u.full_name, u.phone, u.email,
                   da.available_date, da.start_time, da.end_time, da.status AS calendar_status,
                   dp.request_notifications_enabled, dp.preferred_request_area
            FROM donors d
            JOIN users u ON d.user_id = u.user_id
            LEFT JOIN donor_preferences dp ON d.donor_id = dp.donor_id
            LEFT JOIN donor_availability da ON d.donor_id = da.donor_id AND da.available_date = ?
            WHERE u.is_active = TRUE
              AND d.availability_status = 'AVAILABLE'
              AND (da.status IS NULL OR da.status = 'AVAILABLE')
              AND (dp.request_notifications_enabled IS NULL OR dp.request_notifications_enabled = TRUE)
            """);
        List<Object> params = new ArrayList<>();
        params.add(java.sql.Date.valueOf(targetDate));
        if (bloodGroup != null && !bloodGroup.isBlank() && !"ALL".equalsIgnoreCase(bloodGroup)) {
            sb.append(" AND d.blood_group = ? ");
            params.add(bloodGroup.trim().toUpperCase());
        }
        if (city != null && !city.isBlank()) {
            sb.append(" AND (d.city LIKE ? OR dp.preferred_request_area LIKE ?) ");
            params.add("%" + city.trim() + "%");
            params.add("%" + city.trim() + "%");
        }
        sb.append(" ORDER BY (da.availability_id IS NOT NULL) DESC, d.total_donations DESC ");

        List<Map<String, Object>> matches = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sb.toString())) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    boolean consent = rs.getBoolean("consent_contact_sharing");
                    m.put("donorId", rs.getInt("donor_id"));
                    m.put("bloodGroup", rs.getString("blood_group"));
                    m.put("city", rs.getString("city"));
                    m.put("state", rs.getString("state"));
                    m.put("availabilityStatus", rs.getString("availability_status"));
                    m.put("calendarDate", rs.getDate("available_date") != null ? rs.getDate("available_date").toString() : null);
                    m.put("startTime", rs.getTime("start_time") != null ? rs.getTime("start_time").toString().substring(0, 5) : null);
                    m.put("endTime", rs.getTime("end_time") != null ? rs.getTime("end_time").toString().substring(0, 5) : null);
                    m.put("consentGranted", consent);
                    m.put("isMedicallyScreened", rs.getBoolean("is_medically_screened"));
                    m.put("screeningNote", "Medical eligibility must be verified by blood bank clinical screening.");
                    // Privacy protection: mask full donor name & NEVER expose personal phone/email without explicit consent + admin/match approval
                    m.put("donorDisplay", "ADMIN".equals(viewerRole) || consent ? rs.getString("full_name") : "Verified Donor #" + rs.getInt("donor_id"));
                    m.put("contactStatus", consent ? "Consent sharing enabled on request acceptance" : "Protected until donor accepts & consents");
                    matches.add(m);
                }
            }
        }
        return matches;
    }

    /**
     * Privacy-preserving & frequency-capped notification dispatch when a request is submitted.
     */
    public void notifyEligibleDonorsInTx(Connection conn, int requestId, String bloodGroup, String city,
                                         boolean isEmergency, String hospitalName, int requesterUserId) throws SQLException {
        String findSql = """
            SELECT d.donor_id, d.user_id, COALESCE(dp.max_requests_per_period, 3) AS max_req,
                   COALESCE(dp.period_days, 7) AS period_days
            FROM donors d
            JOIN users u ON d.user_id = u.user_id
            LEFT JOIN donor_preferences dp ON d.donor_id = dp.donor_id
            WHERE u.is_active = TRUE
              AND u.user_id <> ?
              AND d.blood_group = ?
              AND d.availability_status = 'AVAILABLE'
              AND (dp.request_notifications_enabled IS NULL OR dp.request_notifications_enabled = TRUE)
            """;
        List<int[]> targets = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(findSql)) {
            ps.setInt(1, requesterUserId);
            ps.setString(2, bloodGroup);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    targets.add(new int[]{rs.getInt("donor_id"), rs.getInt("user_id"), rs.getInt("max_req"), rs.getInt("period_days")});
                }
            }
        }

        for (int[] t : targets) {
            int donorId = t[0], donorUserId = t[1], maxReq = t[2], pDays = t[3];
            // Check duplicate notification guard
            try (PreparedStatement dup = conn.prepareStatement(
                    "SELECT 1 FROM donor_notification_log WHERE donor_id = ? AND blood_request_id = ? AND notification_type = 'BLOOD_MATCH'")) {
                dup.setInt(1, donorId);
                dup.setInt(2, requestId);
                try (ResultSet rs = dup.executeQuery()) {
                    if (rs.next()) continue;
                }
            }
            // Enforce per-period request frequency cap
            int recentCount = 0;
            try (PreparedStatement lim = conn.prepareStatement(
                    "SELECT COUNT(*) FROM donor_notification_log WHERE donor_id = ? AND delivery_status = 'SENT' AND created_at >= DATE_SUB(NOW(), INTERVAL ? DAY)")) {
                lim.setInt(1, donorId);
                lim.setInt(2, pDays);
                try (ResultSet rs = lim.executeQuery()) {
                    if (rs.next()) recentCount = rs.getInt(1);
                }
            }
            if (recentCount >= maxReq) {
                try (PreparedStatement sk = conn.prepareStatement(
                        "INSERT IGNORE INTO donor_notification_log (donor_id, blood_request_id, notification_type, delivery_status) VALUES (?, ?, 'BLOOD_MATCH', 'SKIPPED_LIMIT')")) {
                    sk.setInt(1, donorId);
                    sk.setInt(2, requestId);
                    sk.executeUpdate();
                }
                continue;
            }

            try (PreparedStatement resp = conn.prepareStatement(
                    "INSERT IGNORE INTO blood_request_responses (blood_request_id, donor_id, response_status) VALUES (?, ?, 'NOTIFIED')")) {
                resp.setInt(1, requestId);
                resp.setInt(2, donorId);
                resp.executeUpdate();
            }
            try (PreparedStatement log = conn.prepareStatement(
                    "INSERT IGNORE INTO donor_notification_log (donor_id, blood_request_id, notification_type, delivery_status) VALUES (?, ?, 'BLOOD_MATCH', 'SENT')")) {
                log.setInt(1, donorId);
                log.setInt(2, requestId);
                log.executeUpdate();
            }

            SmartQueueDAO.logInAppNotification(conn, donorUserId, isEmergency ? "EMERGENCY_BLOOD" : "BLOOD_MATCH",
                    (isEmergency ? "URGENT: " : "") + bloodGroup + " Blood Request in " + city,
                    "Compatible request at " + hospitalName + ". Respond in BloodLink without exposing your contact until you consent.",
                    "bloodlink");
        }
    }

    public Map<String, Object> respondToRequest(int requestId, int donorId, String donorName,
                                                String decision, boolean consentContact, String message) throws SQLException {
        String norm = decision != null ? decision.trim().toUpperCase() : "";
        if (!Set.of("ACCEPTED", "DECLINED", "CONTACT_ALLOWED").contains(norm)) {
            throw new IllegalArgumentException("Decision must be ACCEPTED, DECLINED, or CONTACT_ALLOWED.");
        }
        String finalStatus = ("ACCEPTED".equals(norm) && consentContact) ? "CONTACT_ALLOWED" : norm;

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int reqUserId;
                String reqStatus, bg, hosp;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT requester_user_id, status, blood_group_needed, hospital_name FROM blood_requests WHERE request_id = ? FOR UPDATE")) {
                    ps.setInt(1, requestId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Blood request not found.");
                        reqUserId = rs.getInt("requester_user_id");
                        reqStatus = rs.getString("status");
                        bg = rs.getString("blood_group_needed");
                        hosp = rs.getString("hospital_name");
                    }
                }
                if (Set.of("CANCELLED", "EXPIRED", "FULFILLED", "COMPLETED").contains(reqStatus)) {
                    throw new IllegalStateException("Cannot respond: request status is already " + reqStatus + ".");
                }

                Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());
                String upsert = """
                    INSERT INTO blood_request_responses
                        (blood_request_id, donor_id, response_status, message, responded_at, contact_consent_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        response_status = VALUES(response_status),
                        message = VALUES(message),
                        responded_at = VALUES(responded_at),
                        contact_consent_at = COALESCE(VALUES(contact_consent_at), contact_consent_at)
                    """;
                try (PreparedStatement ps = conn.prepareStatement(upsert)) {
                    ps.setInt(1, requestId);
                    ps.setInt(2, donorId);
                    ps.setString(3, finalStatus);
                    ps.setString(4, message);
                    ps.setTimestamp(5, nowTs);
                    if ("CONTACT_ALLOWED".equals(finalStatus)) ps.setTimestamp(6, nowTs); else ps.setNull(6, Types.TIMESTAMP);
                    ps.executeUpdate();
                }

                // Sync legacy donor_responses table for compatibility
                String legacyStatus = "DECLINED".equals(finalStatus) ? "DECLINED" : "ACCEPTED";
                try (PreparedStatement leg = conn.prepareStatement("""
                        INSERT INTO donor_responses (request_id, donor_id, response_status, consent_shared, message)
                        VALUES (?, ?, ?, ?, ?)
                        ON DUPLICATE KEY UPDATE response_status = VALUES(response_status), consent_shared = VALUES(consent_shared), message = VALUES(message)
                        """)) {
                    leg.setInt(1, requestId);
                    leg.setInt(2, donorId);
                    leg.setString(3, legacyStatus);
                    leg.setBoolean(4, "CONTACT_ALLOWED".equals(finalStatus));
                    leg.setString(5, message);
                    leg.executeUpdate();
                }

                if ("CONTACT_ALLOWED".equals(finalStatus) || "ACCEPTED".equals(finalStatus)) {
                    try (PreparedStatement updReq = conn.prepareStatement(
                            "UPDATE blood_requests SET status = ? WHERE request_id = ? AND status IN ('PENDING','NOTIFIED','ACCEPTED')")) {
                        updReq.setString(1, finalStatus);
                        updReq.setInt(2, requestId);
                        updReq.executeUpdate();
                    }
                    SmartQueueDAO.logInAppNotification(conn, reqUserId, "DONOR_RESPONSE",
                            "Donor Responded (" + bg + ")",
                            donorName + " responded (" + finalStatus + ") for " + hosp + ("CONTACT_ALLOWED".equals(finalStatus) ? ". Contact sharing consented." : "."),
                            "bloodlink");
                }
                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("requestId", requestId);
                out.put("responseStatus", finalStatus);
                out.put("contactConsentGranted", "CONTACT_ALLOWED".equals(finalStatus));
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

    public List<Map<String, Object>> getDonorRequestInbox(Connection conn, int donorId) throws SQLException {
        String sql = """
            SELECT br.request_id, br.blood_group_needed, br.units_needed, br.hospital_name, br.city,
                   br.urgency_level, br.is_emergency, br.needed_by_date, br.status AS request_status,
                   resp.response_status, resp.responded_at, resp.contact_consent_at, resp.message
            FROM blood_request_responses resp
            JOIN blood_requests br ON resp.blood_request_id = br.request_id
            WHERE resp.donor_id = ?
            ORDER BY br.is_emergency DESC, br.needed_by_date ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, donorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("requestId", rs.getInt("request_id"));
                    m.put("bloodGroupNeeded", rs.getString("blood_group_needed"));
                    m.put("unitsNeeded", rs.getInt("units_needed"));
                    m.put("hospitalName", rs.getString("hospital_name"));
                    m.put("city", rs.getString("city"));
                    m.put("urgencyLevel", rs.getString("urgency_level"));
                    m.put("isEmergency", rs.getBoolean("is_emergency"));
                    m.put("neededByDate", rs.getDate("needed_by_date").toString());
                    m.put("requestStatus", rs.getString("request_status"));
                    m.put("responseStatus", rs.getString("response_status"));
                    m.put("respondedAt", rs.getTimestamp("responded_at") != null ? rs.getTimestamp("responded_at").toString() : null);
                    m.put("contactConsentAt", rs.getTimestamp("contact_consent_at") != null ? rs.getTimestamp("contact_consent_at").toString() : null);
                    list.add(m);
                }
            }
        }
        return list;
    }

    public void updateRequestLifecycle(int requestId, int actorUserId, String role, String nextStatus) throws SQLException {
        String st = nextStatus.toUpperCase();
        if (!Set.of("FULFILLED", "CANCELLED", "EXPIRED").contains(st)) {
            throw new IllegalArgumentException("Allowed lifecycle updates: FULFILLED, CANCELLED, EXPIRED.");
        }
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int ownerId;
                String hosp, bg;
                try (PreparedStatement chk = conn.prepareStatement(
                        "SELECT requester_user_id, hospital_name, blood_group_needed FROM blood_requests WHERE request_id = ? FOR UPDATE")) {
                    chk.setInt(1, requestId);
                    try (ResultSet rs = chk.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Blood request not found.");
                        ownerId = rs.getInt("requester_user_id");
                        hosp = rs.getString("hospital_name");
                        bg = rs.getString("blood_group_needed");
                    }
                }
                if (ownerId != actorUserId && !Set.of("ADMIN", "DOCTOR", "RECEPTIONIST").contains(role)) {
                    throw new SecurityException("Only authorized hospital staff, Admin, or the requester may update this request.");
                }
                if ("CANCELLED".equals(st) && ownerId != actorUserId && !"ADMIN".equals(role)) {
                    throw new SecurityException("Only the requester or Admin may cancel this request.");
                }

                try (PreparedStatement upd = conn.prepareStatement("UPDATE blood_requests SET status = ? WHERE request_id = ?")) {
                    upd.setString(1, st);
                    upd.setInt(2, requestId);
                    upd.executeUpdate();
                }
                if ("CANCELLED".equals(st) || "FULFILLED".equals(st) || "EXPIRED".equals(st)) {
                    try (PreparedStatement updResp = conn.prepareStatement(
                            "UPDATE blood_request_responses SET response_status = ? WHERE blood_request_id = ? AND response_status = 'NOTIFIED'")) {
                        updResp.setString(1, "FULFILLED".equals(st) ? "FULFILLED" : ("CANCELLED".equals(st) ? "CANCELLED" : "EXPIRED"));
                        updResp.setInt(2, requestId);
                        updResp.executeUpdate();
                    }
                }
                if ("CANCELLED".equals(st)) {
                    try (PreparedStatement dPs = conn.prepareStatement(
                            "SELECT DISTINCT d.user_id FROM blood_request_responses brr JOIN donors d ON brr.donor_id = d.donor_id WHERE brr.blood_request_id = ?")) {
                        dPs.setInt(1, requestId);
                        try (ResultSet dRs = dPs.executeQuery()) {
                            while (dRs.next()) {
                                SmartQueueDAO.logInAppNotification(conn, dRs.getInt(1), "BLOOD_REQUEST_CANCELLED",
                                        "Blood Request Cancelled (" + bg + ")",
                                        "The request at " + hosp + " was cancelled by the requester.", "bloodlink");
                            }
                        }
                    }
                }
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

    public int reportAbuse(int reporterUserId, Integer targetDonorId, Integer targetRequestId, String reason) throws SQLException {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Reason is required.");
        if (targetDonorId == null && targetRequestId == null) {
            throw new IllegalArgumentException("Specify a targetDonorId or targetRequestId to report.");
        }
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO donor_abuse_reports (reporter_user_id, target_donor_id, target_request_id, reason, status) VALUES (?, ?, ?, ?, 'OPEN')",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, reporterUserId);
            if (targetDonorId != null) ps.setInt(2, targetDonorId); else ps.setNull(2, Types.INTEGER);
            if (targetRequestId != null) ps.setInt(3, targetRequestId); else ps.setNull(3, Types.INTEGER);
            ps.setString(4, reason.trim());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getInt(1) : 0;
            }
        }
    }

    public Map<String, Object> getAdminBloodOverview() throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Integer> availCounts = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT availability_status, COUNT(*) c FROM donors GROUP BY availability_status");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) availCounts.put(rs.getString(1), rs.getInt(2));
            }
            out.put("donorStatusBreakdown", availCounts);

            List<Map<String, Object>> reports = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT r.*, u.full_name AS reporter_name
                    FROM donor_abuse_reports r JOIN users u ON r.reporter_user_id = u.user_id
                    ORDER BY r.created_at DESC LIMIT 40
                    """); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("reportId", rs.getInt("report_id"));
                    m.put("reporterName", rs.getString("reporter_name"));
                    m.put("targetDonorId", rs.getObject("target_donor_id"));
                    m.put("targetRequestId", rs.getObject("target_request_id"));
                    m.put("reason", rs.getString("reason"));
                    m.put("status", rs.getString("status"));
                    m.put("adminNote", rs.getString("admin_note"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    reports.add(m);
                }
            }
            out.put("abuseReports", reports);
        }
        return out;
    }

    public void adminModerateReport(int reportId, String status, String note, boolean flagTargetRequest) throws SQLException {
        if (!Set.of("REVIEWED", "DISMISSED", "ACTION_TAKEN").contains(status)) {
            throw new IllegalArgumentException("Invalid report moderation status.");
        }
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                Integer reqId = null;
                try (PreparedStatement chk = conn.prepareStatement("SELECT target_request_id FROM donor_abuse_reports WHERE report_id = ? FOR UPDATE")) {
                    chk.setInt(1, reportId);
                    try (ResultSet rs = chk.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Abuse report not found.");
                        reqId = rs.getObject(1) != null ? rs.getInt(1) : null;
                    }
                }
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE donor_abuse_reports SET status = ?, admin_note = ? WHERE report_id = ?")) {
                    upd.setString(1, status);
                    upd.setString(2, note);
                    upd.setInt(3, reportId);
                    upd.executeUpdate();
                }
                if (flagTargetRequest && reqId != null) {
                    try (PreparedStatement flg = conn.prepareStatement(
                            "UPDATE blood_requests SET is_flagged = TRUE, status = 'REJECTED' WHERE request_id = ?")) {
                        flg.setInt(1, reqId);
                        flg.executeUpdate();
                    }
                }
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
}
