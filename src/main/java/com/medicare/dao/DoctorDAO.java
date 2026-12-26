package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.util.*;

/**
 * JDBC DAO for Doctor profiles, filtering, and availability schedules.
 */
public class DoctorDAO {

    public Map<String, Object> findByUserId(int userId) throws SQLException {
        String sql = """
            SELECT d.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active
            FROM doctors d
            JOIN users u ON d.user_id = u.user_id
            WHERE d.user_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapDoctor(rs) : null;
            }
        }
    }

    public Map<String, Object> findByDoctorId(int doctorId) throws SQLException {
        String sql = """
            SELECT d.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active
            FROM doctors d
            JOIN users u ON d.user_id = u.user_id
            WHERE d.doctor_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapDoctor(rs) : null;
            }
        }
    }

    public List<Map<String, Object>> searchDoctors(String specialization, String query, Boolean availableOnly) throws SQLException {
        return searchDoctors(specialization, query, availableOnly, null);
    }

    public List<Map<String, Object>> searchDoctors(String specialization, String query, Boolean availableOnly, String consultationType) throws SQLException {
        StringBuilder sb = new StringBuilder("""
            SELECT d.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active
            FROM doctors d
            JOIN users u ON d.user_id = u.user_id
            WHERE u.is_active = TRUE
            """);
        List<Object> params = new ArrayList<>();
        if (specialization != null && !specialization.isBlank() && !"ALL".equalsIgnoreCase(specialization)) {
            sb.append(" AND d.specialization = ? ");
            params.add(specialization.trim());
        }
        if (availableOnly != null && availableOnly) {
            sb.append(" AND d.is_available = TRUE AND d.live_status NOT IN ('ON_LEAVE','OFFLINE') ");
        }
        if ("VIDEO".equalsIgnoreCase(consultationType)) {
            sb.append(" AND d.supports_video = TRUE ");
        } else if ("IN_PERSON".equalsIgnoreCase(consultationType)) {
            sb.append(" AND d.supports_in_person = TRUE ");
        }
        if (query != null && !query.isBlank()) {
            sb.append(" AND (u.full_name LIKE ? OR d.specialization LIKE ? OR d.department LIKE ?) ");
            String like = "%" + query.trim() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }
        sb.append(" ORDER BY d.is_available DESC, d.rating DESC, u.full_name ASC ");

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sb.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapDoctor(rs));
                }
            }
        }
        return list;
    }

    public List<String> listSpecializations() throws SQLException {
        String sql = "SELECT DISTINCT specialization FROM doctors ORDER BY specialization ASC";
        List<String> specs = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                specs.add(rs.getString(1));
            }
        }
        return specs;
    }

    public List<Map<String, Object>> getAvailability(int doctorId) throws SQLException {
        String sql = """
            SELECT availability_id, doctor_id, day_of_week, start_time, end_time, slot_duration_minutes, is_active
            FROM doctor_availability
            WHERE doctor_id = ?
            ORDER BY day_of_week ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("availabilityId", rs.getInt("availability_id"));
                    m.put("doctorId", rs.getInt("doctor_id"));
                    m.put("dayOfWeek", rs.getInt("day_of_week"));
                    m.put("startTime", rs.getTime("start_time").toString().substring(0, 5));
                    m.put("endTime", rs.getTime("end_time").toString().substring(0, 5));
                    m.put("slotDurationMinutes", rs.getInt("slot_duration_minutes"));
                    m.put("isActive", rs.getBoolean("is_active"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public void upsertAvailability(int doctorId, int dayOfWeek, String startTime, String endTime,
                                   int slotDuration, boolean active) throws SQLException {
        String sql = """
            INSERT INTO doctor_availability (doctor_id, day_of_week, start_time, end_time, slot_duration_minutes, is_active)
            VALUES (?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                start_time = VALUES(start_time),
                end_time = VALUES(end_time),
                slot_duration_minutes = VALUES(slot_duration_minutes),
                is_active = VALUES(is_active)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            ps.setInt(2, dayOfWeek);
            ps.setTime(3, Time.valueOf(startTime + ":00"));
            ps.setTime(4, Time.valueOf(endTime + ":00"));
            ps.setInt(5, slotDuration);
            ps.setBoolean(6, active);
            ps.executeUpdate();
        }
    }

    public boolean setDoctorAvailable(int doctorId, boolean available) throws SQLException {
        String sql = "UPDATE doctors SET is_available = ? WHERE doctor_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBoolean(1, available);
            ps.setInt(2, doctorId);
            return ps.executeUpdate() > 0;
        }
    }

    public static final Set<String> VALID_LIVE_STATUSES = Set.of(
            "AVAILABLE", "BUSY", "DELAYED", "ON_BREAK", "ON_LEAVE", "OFFLINE"
    );

    public Map<String, Object> updateDoctorLiveStatus(int doctorId, String newStatusRaw, int delayMinutes,
                                                      String note, int actorUserId, boolean isAdminOverride) throws SQLException {
        String newStatus = newStatusRaw == null ? "" : newStatusRaw.trim().toUpperCase();
        if (!VALID_LIVE_STATUSES.contains(newStatus)) {
            throw new IllegalArgumentException("Invalid live doctor status. Must be AVAILABLE, BUSY, DELAYED, ON_BREAK, ON_LEAVE, or OFFLINE.");
        }
        int safeDelay = Math.max(0, Math.min(240, delayMinutes));
        if (!"DELAYED".equals(newStatus) && !"ON_BREAK".equals(newStatus)) {
            safeDelay = 0;
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String prevStatus = "AVAILABLE";
                String docName = "Doctor";
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT d.live_status, du.full_name FROM doctors d JOIN users du ON d.user_id = du.user_id WHERE d.doctor_id = ? FOR UPDATE")) {
                    ps.setInt(1, doctorId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Doctor not found.");
                        prevStatus = rs.getString("live_status");
                        docName = rs.getString("full_name");
                    }
                }

                boolean acceptsNew = !"ON_LEAVE".equals(newStatus) && !"OFFLINE".equals(newStatus);
                Timestamp nowTs = Timestamp.valueOf(AppointmentDAO.nowIst());
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE doctors SET live_status = ?, delay_minutes = ?, status_note = ?, status_updated_at = ?, is_available = ? WHERE doctor_id = ?")) {
                    upd.setString(1, newStatus);
                    upd.setInt(2, safeDelay);
                    upd.setString(3, note);
                    upd.setTimestamp(4, nowTs);
                    upd.setBoolean(5, acceptsNew);
                    upd.setInt(6, doctorId);
                    upd.executeUpdate();
                }

                try (PreparedStatement logPs = conn.prepareStatement(
                        "INSERT INTO doctor_status (doctor_id, previous_status, new_status, delay_minutes, note, updated_by_user_id, is_admin_override, changed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    logPs.setInt(1, doctorId);
                    logPs.setString(2, prevStatus);
                    logPs.setString(3, newStatus);
                    logPs.setInt(4, safeDelay);
                    logPs.setString(5, note);
                    logPs.setInt(6, actorUserId);
                    logPs.setBoolean(7, isAdminOverride);
                    logPs.setTimestamp(8, nowTs);
                    logPs.executeUpdate();
                }

                // Notify affected confirmed patients for today without silently cancelling any appointment
                if ("DELAYED".equals(newStatus) || "ON_BREAK".equals(newStatus) || "ON_LEAVE".equals(newStatus) || "OFFLINE".equals(newStatus)) {
                    String patSql = """
                        SELECT DISTINCT p.user_id, a.appointment_id, a.time_slot
                        FROM appointments a
                        JOIN patients p ON a.patient_id = p.patient_id
                        WHERE a.doctor_id = ? AND a.appointment_date >= ?
                          AND a.status IN ('CONFIRMED', 'CHECKED_IN', 'WAITING')
                        """;
                    try (PreparedStatement pPs = conn.prepareStatement(patSql)) {
                        pPs.setInt(1, doctorId);
                        pPs.setDate(2, java.sql.Date.valueOf(AppointmentDAO.todayIst()));
                        try (ResultSet pRs = pPs.executeQuery()) {
                            while (pRs.next()) {
                                String title = "Doctor Status Update: " + docName + " (" + newStatus + ")";
                                String msg = "DELAYED".equals(newStatus)
                                        ? docName + " is running ~" + safeDelay + " mins late. Your appointment remains active and wait estimates updated."
                                        : ("ON_LEAVE".equals(newStatus) || "OFFLINE".equals(newStatus)
                                            ? docName + " updated status to " + newStatus + (note != null && !note.isBlank() ? " (" + note + ")" : "") + ". Your booking was NOT silently cancelled; contact Front Desk or rebook if needed."
                                            : docName + " is currently " + newStatus.replace('_', ' ') + ".");
                                SmartQueueDAO.logInAppNotification(conn, pRs.getInt("user_id"), "DOCTOR_STATUS_UPDATE", title, msg, "docslot");
                            }
                        }
                    }
                }

                // Recalculate today's Smart Waiting Time Predictor snapshots
                new SmartQueueDAO().recalculateDoctorDateQueue(conn, doctorId, AppointmentDAO.todayIst());
                conn.commit();

                return findByDoctorId(doctorId);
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

    public List<Map<String, Object>> getStatusHistory(int doctorId) throws SQLException {
        String sql = """
            SELECT ds.*, u.full_name AS actor_name
            FROM doctor_status ds
            LEFT JOIN users u ON ds.updated_by_user_id = u.user_id
            WHERE ds.doctor_id = ?
            ORDER BY ds.changed_at DESC
            LIMIT 30
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("statusLogId", rs.getInt("status_log_id"));
                    m.put("doctorId", rs.getInt("doctor_id"));
                    m.put("previousStatus", rs.getString("previous_status"));
                    m.put("newStatus", rs.getString("new_status"));
                    m.put("delayMinutes", rs.getInt("delay_minutes"));
                    m.put("note", rs.getString("note"));
                    m.put("actorName", rs.getString("actor_name"));
                    m.put("isAdminOverride", rs.getBoolean("is_admin_override"));
                    m.put("changedAt", rs.getTimestamp("changed_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public void saveDoctorSchedule(int doctorId, String scheduleDate, String startTime, String endTime,
                                   String breakStart, String breakEnd, String scheduleType, String note,
                                   int adminUserId) throws SQLException {
        java.sql.Date sDate = java.sql.Date.valueOf(scheduleDate);
        String type = scheduleType == null ? "REGULAR" : scheduleType.trim().toUpperCase();
        if (!Set.of("REGULAR", "LEAVE", "SPECIAL_HOURS").contains(type)) {
            throw new IllegalArgumentException("Schedule type must be REGULAR, LEAVE, or SPECIAL_HOURS.");
        }
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String sql = """
                    INSERT INTO doctor_schedule
                        (doctor_id, schedule_date, start_time, end_time, break_start, break_end, schedule_type, note, created_by_user_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        start_time = VALUES(start_time), end_time = VALUES(end_time),
                        break_start = VALUES(break_start), break_end = VALUES(break_end),
                        schedule_type = VALUES(schedule_type), note = VALUES(note), created_by_user_id = VALUES(created_by_user_id)
                    """;
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, sDate);
                    if (startTime != null && !startTime.isBlank()) ps.setTime(3, Time.valueOf(startTime + ":00")); else ps.setNull(3, Types.TIME);
                    if (endTime != null && !endTime.isBlank()) ps.setTime(4, Time.valueOf(endTime + ":00")); else ps.setNull(4, Types.TIME);
                    if (breakStart != null && !breakStart.isBlank()) ps.setTime(5, Time.valueOf(breakStart + ":00")); else ps.setNull(5, Types.TIME);
                    if (breakEnd != null && !breakEnd.isBlank()) ps.setTime(6, Time.valueOf(breakEnd + ":00")); else ps.setNull(6, Types.TIME);
                    ps.setString(7, type);
                    ps.setString(8, note);
                    ps.setInt(9, adminUserId);
                    ps.executeUpdate();
                }

                // Notify affected confirmed patients on that date if schedule changed or leave added
                String patSql = """
                    SELECT DISTINCT p.user_id, du.full_name AS doc_name
                    FROM appointments a
                    JOIN patients p ON a.patient_id = p.patient_id
                    JOIN doctors d ON a.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    WHERE a.doctor_id = ? AND a.appointment_date = ? AND a.status IN ('CONFIRMED','CHECKED_IN','WAITING')
                    """;
                try (PreparedStatement pPs = conn.prepareStatement(patSql)) {
                    pPs.setInt(1, doctorId);
                    pPs.setDate(2, sDate);
                    try (ResultSet rs = pPs.executeQuery()) {
                        while (rs.next()) {
                            SmartQueueDAO.logInAppNotification(conn, rs.getInt("user_id"), "SCHEDULE_CHANGED",
                                    "Doctor Schedule Update (" + sDate + ")",
                                    rs.getString("doc_name") + " schedule updated (" + type + (note != null ? ": " + note : "") + "). Existing bookings remain tracked.",
                                    "docslot");
                        }
                    }
                }
                new SmartQueueDAO().recalculateDoctorDateQueue(conn, doctorId, sDate.toLocalDate());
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

    public Map<String, Object> updateVideoSupport(int doctorId, boolean supportsInPerson, boolean supportsVideo) throws SQLException {
        if (!supportsInPerson && !supportsVideo) {
            throw new IllegalArgumentException("Doctor must support at least In-Person or Video consultation.");
        }
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE doctors SET supports_in_person = ?, supports_video = ? WHERE doctor_id = ?")) {
            ps.setBoolean(1, supportsInPerson);
            ps.setBoolean(2, supportsVideo);
            ps.setInt(3, doctorId);
            ps.executeUpdate();
        }
        return findByDoctorId(doctorId);
    }

    public List<Map<String, Object>> getDoctorSchedules(int doctorId) throws SQLException {
        String sql = "SELECT * FROM doctor_schedule WHERE doctor_id = ? ORDER BY schedule_date DESC LIMIT 20";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("scheduleId", rs.getInt("schedule_id"));
                    m.put("doctorId", rs.getInt("doctor_id"));
                    m.put("scheduleDate", rs.getDate("schedule_date").toString());
                    m.put("startTime", rs.getTime("start_time") != null ? rs.getTime("start_time").toString().substring(0, 5) : null);
                    m.put("endTime", rs.getTime("end_time") != null ? rs.getTime("end_time").toString().substring(0, 5) : null);
                    m.put("breakStart", rs.getTime("break_start") != null ? rs.getTime("break_start").toString().substring(0, 5) : null);
                    m.put("breakEnd", rs.getTime("break_end") != null ? rs.getTime("break_end").toString().substring(0, 5) : null);
                    m.put("scheduleType", rs.getString("schedule_type"));
                    m.put("note", rs.getString("note"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    private Map<String, Object> mapDoctor(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("doctorId", rs.getInt("doctor_id"));
        m.put("userId", rs.getInt("user_id"));
        m.put("username", rs.getString("username"));
        m.put("email", rs.getString("email"));
        m.put("fullName", rs.getString("full_name"));
        m.put("phone", rs.getString("phone"));
        m.put("avatarColor", rs.getString("avatar_color"));
        m.put("isActive", rs.getBoolean("is_active"));
        m.put("specialization", rs.getString("specialization"));
        m.put("qualification", rs.getString("qualification"));
        m.put("experienceYears", rs.getInt("experience_years"));
        m.put("consultationFee", rs.getDouble("consultation_fee"));
        m.put("department", rs.getString("department"));
        m.put("bio", rs.getString("bio"));
        m.put("hospitalWing", rs.getString("hospital_wing"));
        m.put("rating", rs.getDouble("rating"));
        m.put("isAvailable", rs.getBoolean("is_available"));
        m.put("supportsInPerson", rs.getBoolean("supports_in_person"));
        m.put("supportsVideo", rs.getBoolean("supports_video"));
        m.put("liveStatus", rs.getString("live_status"));
        m.put("delayMinutes", rs.getInt("delay_minutes"));
        m.put("statusNote", rs.getString("status_note"));
        m.put("defaultConsultMinutes", rs.getInt("default_consult_minutes"));
        m.put("statusUpdatedAt", rs.getTimestamp("status_updated_at") != null ? rs.getTimestamp("status_updated_at").toString() : null);
        return m;
    }
}
