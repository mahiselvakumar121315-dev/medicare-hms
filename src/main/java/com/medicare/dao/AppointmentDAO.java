package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Transactional JDBC DAO for DocSlot:
 * - Materialized slots & atomic slot reservation (10-min hold)
 * - Fixed ₹200 paid appointment booking & verified transaction recording
 * - Sequential per-doctor per-day token generation (TKN-101+)
 * - 1-hour cancellation rule, same-day 11:59:59 PM IST ₹200 rebooking credit & OTP-verified redemption
 * - Smart Slot Recovery & 10-minute waiting-list offer cascade
 */
public class AppointmentDAO {
    public static final double BOOKING_CHARGE_INR = 200.00;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final ZoneId APP_ZONE = DBConfig.getAppZoneId();

    public static LocalDate todayIst() {
        return LocalDate.now(APP_ZONE);
    }

    public static LocalTime nowTimeIst() {
        return LocalTime.now(APP_ZONE);
    }

    public static LocalDateTime nowIst() {
        return LocalDateTime.now(APP_ZONE);
    }

    public static String formatAppCode(int apptId) {
        return "APP-" + (1000 + apptId);
    }

    public static String formatTokenCode(Integer tokenNum) {
        return tokenNum != null ? "TKN-" + tokenNum : "—";
    }

    /**
     * Expires stale slot reservations, 24-hour credits, and 10-minute waiting-list offers.
     * Can run both inside active transactions and via the background scheduler.
     */
    public void runHousekeeping() throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public void sweepExpiries(Connection conn) throws SQLException {
        Timestamp nowTs = Timestamp.valueOf(nowIst());
        Timestamp warnCutoffTs = Timestamp.valueOf(nowIst().plusHours(3));

        // 1. Warn patients whose ₹200 credit expires before 11:59:59 PM IST today (within 3 hours)
        String warnSql = """
            SELECT rc.credit_id, rc.credit_code, rc.expires_at, p.user_id, du.full_name AS doctor_name
            FROM rebooking_credits rc
            JOIN patients p ON rc.patient_id = p.patient_id
            JOIN doctors d ON rc.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE rc.credit_status = 'AVAILABLE'
              AND rc.expiry_warned = FALSE
              AND rc.expires_at > ?
              AND rc.expires_at <= ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(warnSql)) {
            ps.setTimestamp(1, nowTs);
            ps.setTimestamp(2, warnCutoffTs);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int creditId = rs.getInt("credit_id");
                    String creditCode = rs.getString("credit_code");
                    int userId = rs.getInt("user_id");
                    String docName = rs.getString("doctor_name");
                    String exp = rs.getTimestamp("expires_at").toString();
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE rebooking_credits SET expiry_warned = TRUE WHERE credit_id = ?")) {
                        upd.setInt(1, creditId);
                        upd.executeUpdate();
                    }
                    insertNotification(conn, userId, "CREDIT_EXPIRING",
                            "Same-Day Rebooking Credit Expiring Tonight (₹200)",
                            "Your ₹200 credit " + creditCode + " (originally with " + docName + ") expires at " + exp + " IST.",
                            "docslot");
                }
            }
        }

        // 2. Mark expired same-day rebooking credits (after 11:59:59 PM IST on cancellation_date)
        String expCreditsSql = """
            SELECT rc.credit_id, rc.credit_code, p.user_id
            FROM rebooking_credits rc
            JOIN patients p ON rc.patient_id = p.patient_id
            WHERE rc.credit_status = 'AVAILABLE' AND rc.expires_at <= ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(expCreditsSql)) {
            ps.setTimestamp(1, nowTs);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int creditId = rs.getInt("credit_id");
                    String creditCode = rs.getString("credit_code");
                    int userId = rs.getInt("user_id");
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE rebooking_credits SET credit_status = 'EXPIRED' WHERE credit_id = ?")) {
                        upd.setInt(1, creditId);
                        upd.executeUpdate();
                    }
                    insertNotification(conn, userId, "CREDIT_EXPIRED",
                            "Rebooking Credit Expired",
                            "Your ₹200 same-day rebooking credit (" + creditCode + ") expired at 11:59:59 PM IST on the cancellation date.",
                            "docslot");
                }
            }
        }

        // 3. Expire 10-minute waiting-list offers and cascade to next eligible waiter
        String expWaitSql = """
            SELECT w.waiting_id, w.doctor_id, w.preferred_date, w.offered_slot_id, w.offered_time_slot, p.user_id
            FROM waiting_list w
            JOIN patients p ON w.patient_id = p.patient_id
            WHERE w.offer_status = 'OFFERED' AND w.offer_expiry_time <= NOW()
            FOR UPDATE
            """;
        List<Map<String, Object>> expiredOffers = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(expWaitSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new HashMap<>();
                m.put("waitingId", rs.getInt("waiting_id"));
                m.put("doctorId", rs.getInt("doctor_id"));
                m.put("date", rs.getDate("preferred_date").toLocalDate());
                int sId = rs.getInt("offered_slot_id");
                m.put("slotId", rs.wasNull() ? null : sId);
                m.put("timeSlot", rs.getString("offered_time_slot"));
                m.put("userId", rs.getInt("user_id"));
                expiredOffers.add(m);
            }
        }
        for (Map<String, Object> eo : expiredOffers) {
            int wid = (Integer) eo.get("waitingId");
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE waiting_list SET offer_status = 'EXPIRED' WHERE waiting_id = ?")) {
                upd.setInt(1, wid);
                upd.executeUpdate();
            }
            insertNotification(conn, (Integer) eo.get("userId"), "WAITLIST_EXPIRED",
                    "Waiting-List Slot Offer Expired",
                    "The 10-minute window to accept the recovered slot (" + eo.get("timeSlot") + " on " + eo.get("date") + ") expired.",
                    "docslot");
            Integer slotId = (Integer) eo.get("slotId");
            if (slotId != null) {
                try (PreparedStatement rel = conn.prepareStatement(
                        "UPDATE appointment_slots SET slot_status = 'AVAILABLE', reserved_by_patient_id = NULL, reserved_until = NULL WHERE slot_id = ? AND slot_status = 'RESERVED'")) {
                    rel.setInt(1, slotId);
                    rel.executeUpdate();
                }
                offerSlotToNextWaiter(conn, slotId, (Integer) eo.get("doctorId"), (LocalDate) eo.get("date"), (String) eo.get("timeSlot"));
            }
        }

        // 4. Release any other expired temporary slot holds
        String releaseHolds = """
            UPDATE appointment_slots
            SET slot_status = 'AVAILABLE', reserved_by_patient_id = NULL, reserved_until = NULL
            WHERE slot_status = 'RESERVED' AND reserved_until <= NOW()
            """;
        try (PreparedStatement ps = conn.prepareStatement(releaseHolds)) {
            ps.executeUpdate();
        }

        // 5. Expire stale video consultation rooms past expires_at & bump token_version to invalidate credentials
        String expVideoSql = """
            UPDATE video_consultations
            SET consultation_status = 'EXPIRED', token_version = token_version + 1
            WHERE expires_at IS NOT NULL AND expires_at < ?
              AND consultation_status IN ('SCHEDULED','ROOM_CREATED','WAITING','WAITING_ROOM','DOCTOR_JOINED','PATIENT_JOINED')
            """;
        try (PreparedStatement ps = conn.prepareStatement(expVideoSql)) {
            ps.setTimestamp(1, nowTs);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> getAvailableSlots(int doctorId, LocalDate date, Integer currentPatientId) throws SQLException {
        if (date.isBefore(todayIst())) {
            return Collections.emptyList();
        }
        int dayOfWeek = date.getDayOfWeek().getValue();

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                // Check Admin-configured date override (doctor_schedule: LEAVE or SPECIAL_HOURS)
                String schedType = null;
                Time schedStart = null, schedEnd = null, breakStart = null, breakEnd = null;
                try (PreparedStatement sPs = conn.prepareStatement(
                        "SELECT schedule_type, start_time, end_time, break_start, break_end FROM doctor_schedule WHERE doctor_id = ? AND schedule_date = ? LIMIT 1")) {
                    sPs.setInt(1, doctorId);
                    sPs.setDate(2, java.sql.Date.valueOf(date));
                    try (ResultSet sRs = sPs.executeQuery()) {
                        if (sRs.next()) {
                            schedType = sRs.getString("schedule_type");
                            schedStart = sRs.getTime("start_time");
                            schedEnd = sRs.getTime("end_time");
                            breakStart = sRs.getTime("break_start");
                            breakEnd = sRs.getTime("break_end");
                        }
                    }
                }
                if ("LEAVE".equals(schedType)) {
                    conn.commit();
                    return Collections.emptyList();
                }

                String availSql = """
                    SELECT da.start_time, da.end_time, da.slot_duration_minutes, d.is_available, d.live_status
                    FROM doctor_availability da
                    JOIN doctors d ON da.doctor_id = d.doctor_id
                    WHERE da.doctor_id = ? AND da.day_of_week = ? AND da.is_active = TRUE
                    LIMIT 1
                    """;
                LocalTime start;
                LocalTime end;
                int stepMin;
                boolean docAvailable;
                try (PreparedStatement ps = conn.prepareStatement(availSql)) {
                    ps.setInt(1, doctorId);
                    ps.setInt(2, dayOfWeek);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            conn.commit();
                            return Collections.emptyList();
                        }
                        docAvailable = rs.getBoolean("is_available");
                        String liveSt = rs.getString("live_status");
                        if (!docAvailable || "ON_LEAVE".equals(liveSt) || "OFFLINE".equals(liveSt)) {
                            conn.commit();
                            return Collections.emptyList();
                        }
                        start = schedStart != null ? schedStart.toLocalTime() : rs.getTime("start_time").toLocalTime();
                        end = schedEnd != null ? schedEnd.toLocalTime() : rs.getTime("end_time").toLocalTime();
                        stepMin = rs.getInt("slot_duration_minutes");
                        if (stepMin <= 0) stepMin = 30;
                    }
                }

                // Materialize slots idempotently using minute-of-day arithmetic (prevents LocalTime midnight wraparound)
                List<String> expectedTimes = new ArrayList<>();
                int startMin = start.toSecondOfDay() / 60;
                int endMin = end.toSecondOfDay() / 60;
                int bStartMin = breakStart != null ? breakStart.toLocalTime().toSecondOfDay() / 60 : -1;
                int bEndMin = breakEnd != null ? breakEnd.toLocalTime().toSecondOfDay() / 60 : -1;
                for (int m = startMin; m + stepMin <= endMin; m += stepMin) {
                    if (bStartMin >= 0 && bEndMin > bStartMin && m >= bStartMin && m < bEndMin) {
                        continue;
                    }
                    expectedTimes.add(LocalTime.ofSecondOfDay(m * 60L).format(TIME_FMT));
                }
                String insertSlot = """
                    INSERT IGNORE INTO appointment_slots (doctor_id, slot_date, slot_time, slot_status)
                    VALUES (?, ?, ?, 'AVAILABLE')
                    """;
                try (PreparedStatement ps = conn.prepareStatement(insertSlot)) {
                    for (String slotStr : expectedTimes) {
                        ps.setInt(1, doctorId);
                        ps.setDate(2, java.sql.Date.valueOf(date));
                        ps.setString(3, slotStr);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                // Query materialized slot states + active appointments
                String slotsSql = """
                    SELECT s.slot_id, s.slot_time, s.slot_status, s.reserved_by_patient_id, s.reserved_until,
                           (SELECT COUNT(*) FROM appointments a
                            WHERE a.doctor_id = s.doctor_id AND a.appointment_date = s.slot_date
                              AND a.time_slot = s.slot_time
                              AND a.status IN ('PENDING','BOOKED','CONFIRMED','CHECKED_IN','WAITING','IN_CONSULTATION')) AS active_appt_cnt
                    FROM appointment_slots s
                    WHERE s.doctor_id = ? AND s.slot_date = ?
                    ORDER BY s.slot_time ASC
                    """;
                List<Map<String, Object>> slots = new ArrayList<>();
                LocalTime nowTime = nowTimeIst();
                boolean isToday = date.equals(todayIst());

                try (PreparedStatement ps = conn.prepareStatement(slotsSql)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String slotStr = rs.getString("slot_time");
                            if (!expectedTimes.contains(slotStr)) continue;
                            LocalTime lt = LocalTime.parse(slotStr);
                            boolean pastToday = isToday && !lt.isAfter(nowTime);
                            String status = rs.getString("slot_status");
                            int resPat = rs.getInt("reserved_by_patient_id");
                            boolean resByMe = !rs.wasNull() && currentPatientId != null && resPat == currentPatientId;
                            boolean hasActiveAppt = rs.getInt("active_appt_cnt") > 0;

                            boolean isBooked = "BOOKED".equals(status) || hasActiveAppt;
                            boolean isReservedByOther = "RESERVED".equals(status) && !resByMe;
                            boolean isAvailable = !pastToday && !isBooked && !isReservedByOther;

                            Map<String, Object> s = new LinkedHashMap<>();
                            s.put("slotId", rs.getInt("slot_id"));
                            s.put("time", slotStr);
                            s.put("slotStatus", isBooked ? "BOOKED" : (isReservedByOther ? "RESERVED" : (resByMe ? "RESERVED_BY_ME" : "AVAILABLE")));
                            s.put("available", isAvailable);
                            s.put("booked", isBooked);
                            s.put("reserved", "RESERVED".equals(status));
                            s.put("reservedByMe", resByMe);
                            s.put("past", pastToday);
                            s.put("durationMinutes", stepMin);
                            slots.add(s);
                        }
                    }
                }
                conn.commit();
                return slots;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public Map<String, Object> holdSlot(int patientId, int doctorId, LocalDate date, String timeSlot) throws SQLException {
        if (date.isBefore(todayIst())) {
            throw new IllegalArgumentException("Appointment date cannot be in the past.");
        }
        // Ensure slot exists in schedule
        List<Map<String, Object>> slots = getAvailableSlots(doctorId, date, patientId);
        boolean inSchedule = slots.stream().anyMatch(s -> timeSlot.equals(s.get("time")) && !Boolean.TRUE.equals(s.get("past")));
        if (!inSchedule) {
            throw new IllegalStateException("Selected slot is not available in the doctor's schedule.");
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                String lockSlotSql = """
                    SELECT s.slot_id, s.slot_status, s.reserved_by_patient_id, s.reserved_until,
                           d.is_available, du.full_name AS doctor_name, d.specialization, d.department, d.hospital_wing, d.consultation_fee
                    FROM appointment_slots s
                    JOIN doctors d ON s.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    WHERE s.doctor_id = ? AND s.slot_date = ? AND s.slot_time = ?
                    FOR UPDATE
                    """;
                int slotId;
                String docName;
                String spec;
                String wing;
                double consultationFee;
                try (PreparedStatement ps = conn.prepareStatement(lockSlotSql)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    ps.setString(3, timeSlot);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalStateException("Slot not found.");
                        }
                        if (!rs.getBoolean("is_available")) {
                            throw new IllegalStateException("This doctor is currently unavailable.");
                        }
                        slotId = rs.getInt("slot_id");
                        String status = rs.getString("slot_status");
                        int resPat = rs.getInt("reserved_by_patient_id");
                        boolean resByMe = !rs.wasNull() && resPat == patientId;
                        Timestamp resUntil = rs.getTimestamp("reserved_until");
                        boolean holdActive = resUntil != null && resUntil.toLocalDateTime().isAfter(nowIst());

                        if ("BOOKED".equals(status)) {
                            throw new IllegalStateException("This slot is already booked by another patient.");
                        }
                        if ("RESERVED".equals(status) && !resByMe && holdActive) {
                            throw new IllegalStateException("This slot is temporarily reserved while another patient completes payment.");
                        }
                        docName = rs.getString("doctor_name");
                        spec = rs.getString("specialization");
                        wing = rs.getString("hospital_wing");
                        consultationFee = rs.getDouble("consultation_fee");
                    }
                }

                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE appointment_slots SET slot_status = 'RESERVED', reserved_by_patient_id = ?, reserved_until = DATE_ADD(NOW(), INTERVAL 10 MINUTE) WHERE slot_id = ?")) {
                    upd.setInt(1, patientId);
                    upd.setInt(2, slotId);
                    upd.executeUpdate();
                }

                Timestamp reservedUntil = null;
                try (PreparedStatement q = conn.prepareStatement("SELECT reserved_until FROM appointment_slots WHERE slot_id = ?")) {
                    q.setInt(1, slotId);
                    try (ResultSet rs = q.executeQuery()) {
                        if (rs.next()) reservedUntil = rs.getTimestamp(1);
                    }
                }

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("slotId", slotId);
                out.put("doctorId", doctorId);
                out.put("doctorName", docName);
                out.put("specialization", spec);
                out.put("hospitalWing", wing);
                out.put("appointmentDate", date.toString());
                out.put("timeSlot", timeSlot);
                out.put("consultationFee", consultationFee);
                out.put("bookingFee", BOOKING_CHARGE_INR);
                out.put("totalPayable", BOOKING_CHARGE_INR);
                out.put("reservedUntil", reservedUntil != null ? reservedUntil.toString() : null);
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

    public Map<String, Object> confirmBooking(int patientId, int patientUserId, int doctorId,
                                              LocalDate date, String timeSlot, String priority,
                                              String reason, String paymentMode, Integer creditId,
                                              String paymentOrderRef, Integer waitingId) throws SQLException {
        return confirmBooking(patientId, patientUserId, doctorId, date, timeSlot, priority, reason,
                paymentMode, creditId, "IN_PERSON", paymentOrderRef, waitingId);
    }

    public Map<String, Object> confirmBooking(int patientId, int patientUserId, int doctorId,
                                              LocalDate date, String timeSlot, String priority,
                                              String reason, String paymentMode, Integer creditId,
                                              String consultationType, String paymentOrderRef, Integer waitingId) throws SQLException {
        if (date.isBefore(todayIst())) {
            throw new IllegalArgumentException("Appointment date cannot be in the past.");
        }
        String cType = (consultationType != null && "VIDEO".equalsIgnoreCase(consultationType)) ? "VIDEO" : "IN_PERSON";
        // Ensure slot exists in schedule before transaction
        List<Map<String, Object>> slots = getAvailableSlots(doctorId, date, patientId);
        boolean inSchedule = slots.stream().anyMatch(s -> timeSlot.equals(s.get("time")) && !Boolean.TRUE.equals(s.get("past")));
        if (!inSchedule) {
            throw new IllegalStateException("Selected slot is not available in the doctor's schedule.");
        }

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                // 1. Atomically lock slot row
                String lockSlotSql = """
                    SELECT s.slot_id, s.slot_status, s.reserved_by_patient_id, s.reserved_until,
                           d.is_available, d.live_status, d.supports_in_person, d.supports_video,
                           d.user_id AS doctor_user_id, du.full_name AS doctor_name, d.specialization, d.consultation_fee
                    FROM appointment_slots s
                    JOIN doctors d ON s.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    WHERE s.doctor_id = ? AND s.slot_date = ? AND s.slot_time = ?
                    FOR UPDATE
                    """;
                int slotId;
                int doctorUserId;
                String doctorName;
                String targetSpec;
                double docConsultFee;
                try (PreparedStatement ps = conn.prepareStatement(lockSlotSql)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    ps.setString(3, timeSlot);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalStateException("Selected slot does not exist.");
                        }
                        String docLive = rs.getString("live_status");
                        if (!rs.getBoolean("is_available") || "ON_LEAVE".equals(docLive) || "OFFLINE".equals(docLive)) {
                            throw new IllegalStateException("Doctor is currently unavailable (" + docLive + ").");
                        }
                        if ("VIDEO".equals(cType)) {
                            try (PreparedStatement vcChk = conn.prepareStatement(
                                    "SELECT video_service_enabled FROM video_config WHERE config_id = 1");
                                 ResultSet vcRs = vcChk.executeQuery()) {
                                if (vcRs.next() && !vcRs.getBoolean("video_service_enabled")) {
                                    throw new IllegalStateException("Video consultation service is temporarily disabled by Hospital Admin.");
                                }
                            }
                            if (!rs.getBoolean("supports_video")) {
                                throw new IllegalStateException("Selected doctor only offers In-Person consultations.");
                            }
                        }
                        if ("IN_PERSON".equals(cType) && !rs.getBoolean("supports_in_person")) {
                            throw new IllegalStateException("Selected doctor only offers Video consultations.");
                        }
                        slotId = rs.getInt("slot_id");
                        doctorUserId = rs.getInt("doctor_user_id");
                        doctorName = rs.getString("doctor_name");
                        targetSpec = rs.getString("specialization");
                        docConsultFee = rs.getDouble("consultation_fee");

                        String slotStatus = rs.getString("slot_status");
                        int resPat = rs.getInt("reserved_by_patient_id");
                        boolean resByMe = !rs.wasNull() && resPat == patientId;
                        Timestamp resUntil = rs.getTimestamp("reserved_until");
                        boolean holdValid = resUntil != null && resUntil.toLocalDateTime().isAfter(nowIst());

                        if ("BOOKED".equals(slotStatus)) {
                            throw new IllegalStateException("Slot already booked by another patient.");
                        }
                        if ("RESERVED".equals(slotStatus) && !resByMe && holdValid) {
                            throw new IllegalStateException("Slot is temporarily reserved by another patient.");
                        }
                    }
                }

                // Fetch patient name for confirmation display
                String patientName = "Patient";
                try (PreparedStatement pPs = conn.prepareStatement(
                        "SELECT u.full_name FROM patients p JOIN users u ON p.user_id = u.user_id WHERE p.patient_id = ?")) {
                    pPs.setInt(1, patientId);
                    try (ResultSet pRs = pPs.executeQuery()) {
                        if (pRs.next()) patientName = pRs.getString("full_name");
                    }
                }

                // 2. Double-booking row guard on appointments
                String lockAppt = """
                    SELECT appointment_id FROM appointments
                    WHERE doctor_id = ? AND appointment_date = ? AND time_slot = ?
                      AND status IN ('PENDING','BOOKED','CONFIRMED','CHECKED_IN','WAITING','IN_CONSULTATION')
                    FOR UPDATE
                    """;
                try (PreparedStatement ps = conn.prepareStatement(lockAppt)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    ps.setString(3, timeSlot);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            throw new IllegalStateException("Double booking prevented: this doctor slot is already occupied.");
                        }
                    }
                }

                // 3. Verified ₹200 Gateway Payment OR OTP-verified Same-Day Rebooking Credit
                boolean useCredit = "CREDIT".equalsIgnoreCase(paymentMode);
                String txnRef = null;
                String payMethodUsed = "CREDIT_REBOOKING";
                Integer verifiedPaymentId = null;
                String creditCodeUsed = null;
                String paymentStatusCol;

                if (useCredit) {
                    if (creditId == null) {
                        throw new IllegalArgumentException("Valid rebooking credit ID is required.");
                    }
                    String lockCreditSql = """
                        SELECT rc.*
                        FROM rebooking_credits rc
                        WHERE rc.credit_id = ? AND rc.patient_id = ?
                        FOR UPDATE
                        """;
                    try (PreparedStatement ps = conn.prepareStatement(lockCreditSql)) {
                        ps.setInt(1, creditId);
                        ps.setInt(2, patientId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) {
                                throw new IllegalArgumentException("Rebooking credit not found for your account.");
                            }
                            creditCodeUsed = rs.getString("credit_code");
                            String cStatus = rs.getString("credit_status");
                            Timestamp expTs = rs.getTimestamp("expires_at");
                            LocalDate cancelDate = rs.getDate("cancellation_date").toLocalDate();
                            Integer usedAppt = rs.getObject("used_for_appointment_id") != null ? rs.getInt("used_for_appointment_id") : null;

                            if ("USED".equals(cStatus) || usedAppt != null) {
                                throw new IllegalStateException("This ₹200 rebooking credit (" + creditCodeUsed + ") has already been used.");
                            }
                            if ("EXPIRED".equals(cStatus) || !expTs.toLocalDateTime().isAfter(nowIst()) || !todayIst().equals(cancelDate)) {
                                try (PreparedStatement markExp = conn.prepareStatement(
                                        "UPDATE rebooking_credits SET credit_status = 'EXPIRED' WHERE credit_id = ?")) {
                                    markExp.setInt(1, creditId);
                                    markExp.executeUpdate();
                                }
                                throw new IllegalStateException("This ₹200 rebooking credit (" + creditCodeUsed + ") expired at 11:59:59 PM on " + cancelDate + ".");
                            }
                            if (!date.equals(cancelDate)) {
                                throw new IllegalStateException("Same-day rebooking policy: credit " + creditCodeUsed + " can only be used for appointments on " + cancelDate + ".");
                            }
                        }
                    }

                    // Enforce mandatory verified mobile OTP for this patient & credit
                    String checkOtpSql = """
                        SELECT otp_id, created_at FROM otp_verifications
                        WHERE patient_id = ? AND credit_id = ? AND verified = TRUE
                        ORDER BY otp_id DESC
                        LIMIT 1
                        FOR UPDATE
                        """;
                    try (PreparedStatement oPs = conn.prepareStatement(checkOtpSql)) {
                        oPs.setInt(1, patientId);
                        oPs.setInt(2, creditId);
                        try (ResultSet oRs = oPs.executeQuery()) {
                            if (!oRs.next()) {
                                throw new SecurityException("Mandatory mobile OTP verification required before redeeming your ₹200 rebooking credit.");
                            }
                            Timestamp otpAt = oRs.getTimestamp("created_at");
                            if (otpAt.toLocalDateTime().plusMinutes(30).isBefore(nowIst())) {
                                throw new SecurityException("Your OTP verification session has expired. Please request and verify a fresh OTP.");
                            }
                        }
                    }
                    paymentStatusCol = "CREDIT_APPLIED";
                } else {
                    if (paymentOrderRef == null || paymentOrderRef.isBlank()) {
                        throw new IllegalStateException("Payment verification required before booking confirmation.");
                    }
                    String lockPaySql = """
                        SELECT payment_id, patient_id, appointment_id, amount, payment_method, transaction_reference, payment_status
                        FROM payments
                        WHERE payment_order_ref = ?
                        FOR UPDATE
                        """;
                    try (PreparedStatement ps = conn.prepareStatement(lockPaySql)) {
                        ps.setString(1, paymentOrderRef.trim());
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) {
                                throw new IllegalStateException("Payment order not found. Please initiate UPI payment first.");
                            }
                            if (rs.getInt("patient_id") != patientId) {
                                throw new SecurityException("Unauthorized payment order access.");
                            }
                            if (rs.getObject("appointment_id") != null) {
                                throw new IllegalStateException("Duplicate payment prevented: this transaction is already linked to another appointment.");
                            }
                            if (!"SUCCESS".equals(rs.getString("payment_status"))) {
                                throw new IllegalStateException("Payment status is " + rs.getString("payment_status") + ". Complete ₹200 payment before confirming booking.");
                            }
                            if (rs.getDouble("amount") < BOOKING_CHARGE_INR) {
                                throw new IllegalStateException("Verified payment amount is less than ₹200 booking fee.");
                            }
                            verifiedPaymentId = rs.getInt("payment_id");
                            payMethodUsed = rs.getString("payment_method");
                            txnRef = rs.getString("transaction_reference");
                        }
                    }
                    paymentStatusCol = "PAID";
                }

                // 4. Atomic per-doctor per-day sequential token generation starting at TKN-101 (never reuses cancelled tokens)
                int nextToken = 101;
                String maxTokSql = """
                    SELECT COALESCE(MAX(token_number), 100) + 1
                    FROM queue_tokens
                    WHERE doctor_id = ? AND session_date = ?
                    FOR UPDATE
                    """;
                try (PreparedStatement ps = conn.prepareStatement(maxTokSql)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) nextToken = rs.getInt(1);
                    }
                }

                // 5. Insert confirmed appointment
                String insertAppt = """
                    INSERT INTO appointments
                        (patient_id, doctor_id, slot_id, token_number, appointment_date, time_slot,
                         priority, consultation_type, reason, booking_amount, payment_status, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED')
                    """;
                int appointmentId;
                try (PreparedStatement ps = conn.prepareStatement(insertAppt, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, patientId);
                    ps.setInt(2, doctorId);
                    ps.setInt(3, slotId);
                    ps.setInt(4, nextToken);
                    ps.setDate(5, java.sql.Date.valueOf(date));
                    ps.setString(6, timeSlot);
                    ps.setString(7, priority);
                    ps.setString(8, cType);
                    ps.setString(9, reason);
                    ps.setDouble(10, BOOKING_CHARGE_INR);
                    ps.setString(11, paymentStatusCol);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to create appointment");
                        appointmentId = keys.getInt(1);
                    }
                }

                // 6. Link verified payment OR atomically mark one-time rebooking credit USED
                if (useCredit) {
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE rebooking_credits SET credit_status = 'USED', used_for_appointment_id = ? WHERE credit_id = ? AND credit_status = 'AVAILABLE' AND used_for_appointment_id IS NULL")) {
                        upd.setInt(1, appointmentId);
                        upd.setInt(2, creditId);
                        if (upd.executeUpdate() != 1) {
                            throw new IllegalStateException("Rebooking credit was already used concurrently.");
                        }
                    }
                } else {
                    try (PreparedStatement upd = conn.prepareStatement(
                            "UPDATE payments SET appointment_id = ?, slot_id = ? WHERE payment_id = ? AND appointment_id IS NULL")) {
                        upd.setInt(1, appointmentId);
                        upd.setInt(2, slotId);
                        upd.setInt(3, verifiedPaymentId);
                        if (upd.executeUpdate() != 1) {
                            throw new IllegalStateException("Payment transaction could not be bound (duplicate usage blocked).");
                        }
                    }
                }

                // 7. Insert queue token + mark slot BOOKED + immutable token & status history
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO queue_tokens (appointment_id, doctor_id, session_date, token_number, queue_status) VALUES (?, ?, ?, ?, 'WAITING')")) {
                    ps.setInt(1, appointmentId);
                    ps.setInt(2, doctorId);
                    ps.setDate(3, java.sql.Date.valueOf(date));
                    ps.setInt(4, nextToken);
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE appointment_slots SET slot_status = 'BOOKED', reserved_by_patient_id = NULL, reserved_until = NULL WHERE slot_id = ?")) {
                    ps.setInt(1, slotId);
                    ps.executeUpdate();
                }

                if (waitingId != null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE waiting_list SET offer_status = 'COMPLETED' WHERE waiting_id = ? AND patient_id = ?")) {
                        ps.setInt(1, waitingId);
                        ps.setInt(2, patientId);
                        ps.executeUpdate();
                    }
                }

                String apptCode = formatAppCode(appointmentId);
                String tokCode = formatTokenCode(nextToken);
                String auditNote = useCredit
                        ? "Confirmed same-day rebooking via ₹200 credit " + creditCodeUsed + " (₹0 additional charge)"
                        : "Confirmed via ₹200 " + payMethodUsed + " (" + txnRef + ")";

                insertTokenHistory(conn, appointmentId, patientId, doctorId, date, nextToken, "CONFIRMED", auditNote);
                insertHistory(conn, appointmentId, null, "CONFIRMED", patientUserId, auditNote);

                // Feature 2 & 5 & 1: Create cryptographic QR row, Video Room (if VIDEO), and Initial Wait Prediction
                SmartQueueDAO sq = new SmartQueueDAO();
                sq.ensureQrRowInTx(conn, appointmentId, date);
                if ("VIDEO".equals(cType)) {
                    new VideoConsultationDAO().createRoomInTx(conn, appointmentId, doctorId, patientId, date, timeSlot);
                }
                Map<String, Object> waitPred = sq.calculateAndSaveWaitPrediction(conn, appointmentId);

                if (useCredit) {
                    insertNotification(conn, patientUserId, "REBOOKING_SUCCESS",
                            "Same-Day Rebooking Confirmed (" + tokCode + ")",
                            apptCode + " booked with " + doctorName + " on " + date + " at " + timeSlot + " using credit " + creditCodeUsed + " (₹0 payable).",
                            "docslot");
                } else {
                    insertNotification(conn, patientUserId, "PAYMENT_SUCCESS",
                            "Payment Verified: ₹200 (" + txnRef + ")",
                            "₹200 " + payMethodUsed + " booking payment succeeded for " + doctorName + ".",
                            "docslot");
                    insertNotification(conn, patientUserId, "APPOINTMENT_CONFIRMED",
                            "Appointment Confirmed (" + apptCode + " / " + tokCode + ")",
                            doctorName + " on " + date + " at " + timeSlot + ". Track your live queue in DocSlot.",
                            "docslot");
                }
                insertNotification(conn, doctorUserId, "APPOINTMENT_REMINDER",
                        "New Paid Booking (" + tokCode + ")",
                        "Confirmed appointment with " + patientName + " on " + date + " at " + timeSlot + ": " + reason,
                        "docslot");

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("appointmentId", appointmentId);
                out.put("appointmentCode", apptCode);
                out.put("patientName", patientName);
                out.put("doctorId", doctorId);
                out.put("doctorName", doctorName);
                out.put("specialization", targetSpec);
                out.put("consultationFee", docConsultFee);
                out.put("appointmentDate", date.toString());
                out.put("timeSlot", timeSlot);
                out.put("tokenNumber", nextToken);
                out.put("tokenCode", tokCode);
                out.put("tokenFormatted", String.valueOf(nextToken));
                out.put("bookingAmount", BOOKING_CHARGE_INR);
                out.put("amountPaidNow", useCredit ? 0.0 : BOOKING_CHARGE_INR);
                out.put("paymentStatus", paymentStatusCol);
                out.put("paymentMethod", payMethodUsed);
                out.put("transactionReference", txnRef);
                out.put("creditCode", creditCodeUsed);
                out.put("consultationType", cType);
                out.put("waitPrediction", waitPred);
                out.put("status", "CONFIRMED");
                return out;
            } catch (SQLException e) {
                conn.rollback();
                if (e.getErrorCode() == 1062) {
                    throw new IllegalStateException("Slot or token conflict detected. Another patient just confirmed this slot.");
                }
                throw e;
            } catch (RuntimeException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public Map<String, Object> getCancelPreview(int appointmentId, int patientId) throws SQLException {
        String sql = """
            SELECT a.*, du.full_name AS doctor_name, d.specialization
            FROM appointments a
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE a.appointment_id = ? AND a.patient_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, appointmentId);
            ps.setInt(2, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                LocalDate d = rs.getDate("appointment_date").toLocalDate();
                LocalTime t = LocalTime.parse(rs.getString("time_slot"));
                LocalDateTime apptDt = LocalDateTime.of(d, t);
                LocalDateTime deadline = apptDt.minusHours(1);
                long minsLeft = ChronoUnit.MINUTES.between(nowIst(), apptDt);
                boolean eligible = minsLeft >= 60;
                String payStatus = rs.getString("payment_status");
                boolean willIssueCredit = eligible && "PAID".equals(payStatus);
                LocalDate cancelDate = todayIst();
                Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("appointmentId", appointmentId);
                out.put("appointmentCode", formatAppCode(appointmentId));
                out.put("tokenNumber", tok);
                out.put("tokenCode", formatTokenCode(tok));
                out.put("doctorName", rs.getString("doctor_name"));
                out.put("specialization", rs.getString("specialization"));
                out.put("appointmentDate", d.toString());
                out.put("timeSlot", rs.getString("time_slot"));
                out.put("status", rs.getString("status"));
                out.put("paymentStatus", payStatus);
                out.put("minutesUntilAppointment", minsLeft);
                out.put("cancellationDeadline", deadline.toString().replace('T', ' '));
                out.put("eligibleForCredit", eligible);
                out.put("willIssueCredit", willIssueCredit);
                out.put("creditAmount", BOOKING_CHARGE_INR);
                out.put("cancellationDate", cancelDate.toString());
                out.put("creditValidUntil", cancelDate + " 23:59:59");
                out.put("creditValidUntilLabel", "11:59:59 PM on " + cancelDate + " (Asia/Kolkata)");
                return out;
            }
        }
    }

    public Map<String, Object> cancelAppointment(int appointmentId, int actorUserId, String actorRole, Integer actorProfileId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                String fetchSql = """
                    SELECT a.*, p.user_id AS patient_user_id, d.user_id AS doctor_user_id,
                           pu.full_name AS patient_name, du.full_name AS doctor_name
                    FROM appointments a
                    JOIN patients p ON a.patient_id = p.patient_id
                    JOIN users pu ON p.user_id = pu.user_id
                    JOIN doctors d ON a.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    WHERE a.appointment_id = ?
                    FOR UPDATE
                    """;
                int patId, docId, patUserId, docUserId;
                Integer slotId, origToken;
                LocalDate apptDate;
                String timeSlot, oldStatus, payStatus, docName, patName;

                try (PreparedStatement ps = conn.prepareStatement(fetchSql)) {
                    ps.setInt(1, appointmentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Appointment not found.");
                        }
                        patId = rs.getInt("patient_id");
                        docId = rs.getInt("doctor_id");
                        slotId = rs.getObject("slot_id") != null ? rs.getInt("slot_id") : null;
                        origToken = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                        patUserId = rs.getInt("patient_user_id");
                        docUserId = rs.getInt("doctor_user_id");
                        apptDate = rs.getDate("appointment_date").toLocalDate();
                        timeSlot = rs.getString("time_slot");
                        oldStatus = rs.getString("status");
                        payStatus = rs.getString("payment_status");
                        docName = rs.getString("doctor_name");
                        patName = rs.getString("patient_name");
                    }
                }

                if ("PATIENT".equals(actorRole) && (actorProfileId == null || actorProfileId != patId)) {
                    throw new SecurityException("You can only cancel your own appointments.");
                }
                if ("DOCTOR".equals(actorRole) && (actorProfileId == null || actorProfileId != docId)) {
                    throw new SecurityException("Doctors can only cancel their own appointments.");
                }
                if ("CANCELLED".equals(oldStatus) || "COMPLETED".equals(oldStatus) || "NO_SHOW".equals(oldStatus)) {
                    throw new IllegalStateException("Appointment is already " + oldStatus + ".");
                }

                LocalDateTime nowDt = nowIst();
                LocalDate cancelDate = todayIst();
                LocalDateTime apptDt = LocalDateTime.of(apptDate, LocalTime.parse(timeSlot));
                long minsLeft = ChronoUnit.MINUTES.between(nowDt, apptDt);
                boolean eligibleByTime = minsLeft >= 60;

                // Mark appointment & token CANCELLED while preserving original token_number forever
                try (PreparedStatement ps = conn.prepareStatement("UPDATE appointments SET status = 'CANCELLED' WHERE appointment_id = ?")) {
                    ps.setInt(1, appointmentId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE queue_tokens SET queue_status = 'CANCELLED' WHERE appointment_id = ?")) {
                    ps.setInt(1, appointmentId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE video_consultations SET consultation_status = 'CANCELLED', token_version = token_version + 1 WHERE appointment_id = ?")) {
                    ps.setInt(1, appointmentId);
                    ps.executeUpdate();
                }
                new VideoConsultationDAO().logAuditInTx(conn, null, appointmentId, actorUserId, actorRole,
                        "SESSION_CANCELLED", oldStatus, "CANCELLED", "Appointment cancelled; meeting room credentials invalidated.", null);
                if (origToken != null) {
                    insertTokenHistory(conn, appointmentId, patId, docId, apptDate, origToken, "CANCELLED",
                            eligibleByTime && "PAID".equals(payStatus)
                                    ? "Original token preserved; same-day ₹200 rebooking credit generated"
                                    : "Original token preserved; cancelled without free rebooking credit");
                }

                Integer createdCreditId = null;
                String createdCreditCode = null;
                Timestamp creditExpiry = null;

                if (eligibleByTime && "PAID".equals(payStatus)) {
                    LocalDateTime endOfDay = cancelDate.atTime(23, 59, 59);
                    creditExpiry = Timestamp.valueOf(endOfDay);
                    createdCreditCode = "MC-CRD-" + String.format("%04d", appointmentId) + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

                    String insCred = """
                        INSERT INTO rebooking_credits
                            (credit_code, patient_id, original_appointment_id, doctor_id, credit_amount, usage_limit, cancellation_date, expires_at, credit_status)
                        VALUES (?, ?, ?, ?, ?, 1, ?, ?, 'AVAILABLE')
                        """;
                    try (PreparedStatement ps = conn.prepareStatement(insCred, Statement.RETURN_GENERATED_KEYS)) {
                        ps.setString(1, createdCreditCode);
                        ps.setInt(2, patId);
                        ps.setInt(3, appointmentId);
                        ps.setInt(4, docId);
                        ps.setDouble(5, BOOKING_CHARGE_INR);
                        ps.setDate(6, java.sql.Date.valueOf(cancelDate));
                        ps.setTimestamp(7, creditExpiry);
                        ps.executeUpdate();
                        try (ResultSet keys = ps.getGeneratedKeys()) {
                            if (keys.next()) createdCreditId = keys.getInt(1);
                        }
                    }
                    insertHistory(conn, appointmentId, oldStatus, "CANCELLED", actorUserId,
                            "Eligible cancellation (>=1h prior). One-time ₹200 same-day credit " + createdCreditCode + " expires 11:59:59 PM on " + cancelDate + ".");
                    insertNotification(conn, patUserId, "CREDIT_CREATED",
                            "₹200 Same-Day Rebooking Credit Issued (" + createdCreditCode + ")",
                            "Valid for one-time same-day rebooking until 11:59:59 PM on " + cancelDate + " (Asia/Kolkata). Verify mobile OTP in My Appointments to use.",
                            "docslot");
                } else {
                    String reasonNote = !eligibleByTime
                            ? "Late cancellation (<1 hour prior). No free rebooking credit issued per policy."
                            : "Appointment cancelled (rebooking credit already applied previously; no duplicate credit).";
                    insertHistory(conn, appointmentId, oldStatus, "CANCELLED", actorUserId, reasonNote);
                }

                String apptCode = formatAppCode(appointmentId);
                String origTokCode = formatTokenCode(origToken);
                insertNotification(conn, patUserId, "APPOINTMENT_CANCELLED",
                        "Appointment Cancelled (" + apptCode + " / " + origTokCode + ")",
                        "Your appointment with " + docName + " on " + apptDate + " at " + timeSlot + " is cancelled.",
                        "docslot");
                insertNotification(conn, docUserId, "APPOINTMENT_CANCELLED",
                        "Appointment Cancelled by " + ("PATIENT".equals(actorRole) ? patName : "Staff"),
                        "Slot " + timeSlot + " on " + apptDate + " has been freed.",
                        "docslot");

                // Smart Slot Recovery: release slot & immediately offer to first eligible waiting-list patient
                Integer offeredWaitId = null;
                if (slotId != null) {
                    try (PreparedStatement rel = conn.prepareStatement(
                            "UPDATE appointment_slots SET slot_status = 'AVAILABLE', reserved_by_patient_id = NULL, reserved_until = NULL WHERE slot_id = ?")) {
                        rel.setInt(1, slotId);
                        rel.executeUpdate();
                    }
                    if (apptDt.isAfter(nowDt)) {
                        offeredWaitId = offerSlotToNextWaiter(conn, slotId, docId, apptDate, timeSlot);
                    }
                }

                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("appointmentId", appointmentId);
                out.put("appointmentCode", apptCode);
                out.put("originalTokenNumber", origToken);
                out.put("originalTokenCode", origTokCode);
                out.put("doctorName", docName);
                out.put("appointmentDate", apptDate.toString());
                out.put("timeSlot", timeSlot);
                out.put("status", "CANCELLED");
                out.put("eligibleForCredit", eligibleByTime);
                out.put("creditIssued", createdCreditId != null);
                out.put("creditId", createdCreditId);
                out.put("creditCode", createdCreditCode);
                out.put("creditAmount", createdCreditId != null ? BOOKING_CHARGE_INR : 0.0);
                out.put("usageLimit", 1);
                out.put("cancellationDate", cancelDate.toString());
                out.put("creditExpiresAt", creditExpiry != null ? creditExpiry.toString() : null);
                out.put("validUntilDisplay", createdCreditId != null ? ("11:59:59 PM on " + cancelDate + " (Asia/Kolkata)") : null);
                out.put("slotRecoveredToWaitlist", offeredWaitId != null);
                out.put("offeredWaitingId", offeredWaitId);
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

    /**
     * Finds the next WAITING patient in queue_position order for (doctorId, date, timeSlot or ANY),
     * temporarily reserves the slot for 10 minutes, and notifies them.
     */
    public Integer offerSlotToNextWaiter(Connection conn, int slotId, int doctorId, LocalDate date, String timeSlot) throws SQLException {
        String findWaitSql = """
            SELECT w.waiting_id, w.patient_id, p.user_id, du.full_name AS doctor_name
            FROM waiting_list w
            JOIN patients p ON w.patient_id = p.patient_id
            JOIN doctors d ON w.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE w.doctor_id = ?
              AND w.preferred_date = ?
              AND w.offer_status = 'WAITING'
              AND (w.preferred_time IS NULL OR w.preferred_time = '' OR w.preferred_time = 'ANY' OR w.preferred_time = ?)
            ORDER BY w.queue_position ASC, w.created_at ASC
            LIMIT 1
            FOR UPDATE
            """;
        Integer waitingId = null;
        int waitPatientId = 0;
        int waitUserId = 0;
        String docName = "Doctor";

        try (PreparedStatement ps = conn.prepareStatement(findWaitSql)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, java.sql.Date.valueOf(date));
            ps.setString(3, timeSlot);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    waitingId = rs.getInt("waiting_id");
                    waitPatientId = rs.getInt("patient_id");
                    waitUserId = rs.getInt("user_id");
                    docName = rs.getString("doctor_name");
                }
            }
        }

        if (waitingId == null) {
            return null;
        }

        // Hold slot for 10 minutes exclusively for this waiting-list patient
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE appointment_slots SET slot_status = 'RESERVED', reserved_by_patient_id = ?, reserved_until = DATE_ADD(NOW(), INTERVAL 10 MINUTE) WHERE slot_id = ?")) {
            ps.setInt(1, waitPatientId);
            ps.setInt(2, slotId);
            ps.executeUpdate();
        }

        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE waiting_list SET offer_status = 'OFFERED', offered_slot_id = ?, offered_time_slot = ?, offer_expiry_time = DATE_ADD(NOW(), INTERVAL 10 MINUTE) WHERE waiting_id = ?")) {
            ps.setInt(1, slotId);
            ps.setString(2, timeSlot);
            ps.setInt(3, waitingId);
            ps.executeUpdate();
        }

        insertNotification(conn, waitUserId, "WAITLIST_OFFER",
                "Slot Recovered! 10-Min Offer with " + docName,
                "A slot opened on " + date + " at " + timeSlot + ". Accept and confirm within 10 minutes in DocSlot Waiting List.",
                "docslot");

        return waitingId;
    }

    public Map<String, Object> getLiveTokenTracker(int appointmentId, int viewerUserId, String viewerRole, Integer viewerProfileId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            sweepExpiries(conn);
            conn.commit();
            conn.setAutoCommit(true);

            String sql = """
                SELECT a.*, du.full_name AS doctor_name, d.specialization, d.department, d.hospital_wing,
                       pu.full_name AS patient_name,
                       qt.queue_status,
                       p.transaction_reference, p.payment_method, p.payment_date,
                       COALESCE((SELECT da.slot_duration_minutes FROM doctor_availability da
                                 WHERE da.doctor_id = a.doctor_id AND da.day_of_week = (WEEKDAY(a.appointment_date) + 1) LIMIT 1), 15) AS slot_duration
                FROM appointments a
                JOIN doctors d ON a.doctor_id = d.doctor_id
                JOIN users du ON d.user_id = du.user_id
                JOIN patients pt ON a.patient_id = pt.patient_id
                JOIN users pu ON pt.user_id = pu.user_id
                LEFT JOIN queue_tokens qt ON a.appointment_id = qt.appointment_id
                LEFT JOIN payments p ON a.appointment_id = p.appointment_id
                WHERE a.appointment_id = ?
                LIMIT 1
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, appointmentId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    int patId = rs.getInt("patient_id");
                    int docId = rs.getInt("doctor_id");
                    if ("PATIENT".equals(viewerRole) && (viewerProfileId == null || viewerProfileId != patId)) {
                        throw new SecurityException("Unauthorized access to appointment tracker.");
                    }
                    if ("DOCTOR".equals(viewerRole) && (viewerProfileId == null || viewerProfileId != docId)) {
                        throw new SecurityException("Unauthorized access to appointment tracker.");
                    }

                    java.sql.Date apptDate = rs.getDate("appointment_date");
                    Integer patientToken = rs.getObject("token_number") != null ? rs.getInt("token_number") : 0;
                    int duration = rs.getInt("slot_duration");
                    if (duration <= 0) duration = 15;

                    // Current serving token for this doctor & session date
                    int currentServing = 0;
                    String servSql = """
                        SELECT token_number FROM queue_tokens
                        WHERE doctor_id = ? AND session_date = ? AND queue_status = 'IN_CONSULTATION'
                        ORDER BY token_number ASC LIMIT 1
                        """;
                    try (PreparedStatement sPs = conn.prepareStatement(servSql)) {
                        sPs.setInt(1, docId);
                        sPs.setDate(2, apptDate);
                        try (ResultSet sRs = sPs.executeQuery()) {
                            if (sRs.next()) currentServing = sRs.getInt(1);
                        }
                    }
                    if (currentServing == 0) {
                        String lastDoneSql = """
                            SELECT COALESCE(MAX(token_number), 0) FROM queue_tokens
                            WHERE doctor_id = ? AND session_date = ? AND queue_status = 'COMPLETED'
                            """;
                        try (PreparedStatement lPs = conn.prepareStatement(lastDoneSql)) {
                            lPs.setInt(1, docId);
                            lPs.setDate(2, apptDate);
                            try (ResultSet lRs = lPs.executeQuery()) {
                                if (lRs.next()) currentServing = lRs.getInt(1);
                            }
                        }
                    }

                    // Dynamic Smart Waiting Time Predictor (historical avg + clinical priority + live doctor status + delay)
                    Map<String, Object> pred;
                    conn.setAutoCommit(false);
                    try {
                        pred = new SmartQueueDAO().calculateAndSaveWaitPrediction(conn, appointmentId);
                        conn.commit();
                    } finally {
                        conn.setAutoCommit(true);
                    }

                    String qStatus = rs.getString("queue_status");
                    int ahead = pred != null && pred.get("patientsAhead") != null ? (Integer) pred.get("patientsAhead") : 0;
                    Object estWaitObj = pred != null ? pred.get("estimatedWaitingMinutes") : 0;

                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("appointmentId", appointmentId);
                    out.put("appointmentCode", formatAppCode(appointmentId));
                    out.put("doctorId", docId);
                    out.put("doctorName", rs.getString("doctor_name"));
                    out.put("specialization", rs.getString("specialization"));
                    out.put("department", rs.getString("department"));
                    out.put("hospitalWing", rs.getString("hospital_wing"));
                    out.put("patientName", rs.getString("patient_name"));
                    out.put("appointmentDate", apptDate.toString());
                    out.put("timeSlot", rs.getString("time_slot"));
                    out.put("consultationType", rs.getString("consultation_type"));
                    out.put("appointmentStatus", rs.getString("status"));
                    out.put("queueStatus", qStatus != null ? qStatus : rs.getString("status"));
                    out.put("patientToken", patientToken);
                    out.put("patientTokenCode", formatTokenCode(patientToken));
                    out.put("patientTokenFormatted", String.valueOf(patientToken));
                    out.put("currentlyServingToken", currentServing);
                    out.put("currentlyServingCode", currentServing > 0 ? formatTokenCode(currentServing) : "—");
                    out.put("currentlyServingFormatted", currentServing > 0 ? String.valueOf(currentServing) : "000");
                    out.put("patientsAhead", ahead);
                    out.put("slotDurationMinutes", duration);
                    out.put("estimatedWaitingMinutes", estWaitObj);
                    out.put("doctorStatus", pred != null ? pred.get("doctorStatus") : "AVAILABLE");
                    out.put("delayMinutes", pred != null ? pred.get("delayMinutes") : 0);
                    out.put("statusNote", pred != null ? pred.get("statusNote") : null);
                    out.put("predictorStatus", pred != null ? pred.get("predictorStatus") : "READY");
                    out.put("usingHistoricalAvg", pred != null && Boolean.TRUE.equals(pred.get("usingHistoricalAvg")));
                    out.put("avgConsultMinutes", pred != null ? pred.get("avgConsultMinutes") : duration);
                    out.put("lastUpdatedAt", pred != null ? pred.get("lastUpdatedAt") : null);
                    out.put("disclaimer", pred != null ? pred.get("disclaimer") : null);
                    out.put("bookingAmount", rs.getDouble("booking_amount"));
                    out.put("paymentStatus", rs.getString("payment_status"));
                    out.put("transactionReference", rs.getString("transaction_reference"));
                    out.put("doctorNotes", rs.getString("doctor_notes"));
                    return out;
                }
            }
        }
    }

    public boolean doctorQueueAction(int appointmentId, int doctorId, int doctorUserId, String action, String notes) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                String fetchSql = """
                    SELECT a.*, p.user_id AS patient_user_id, du.full_name AS doctor_name
                    FROM appointments a
                    JOIN patients p ON a.patient_id = p.patient_id
                    JOIN doctors d ON a.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    WHERE a.appointment_id = ?
                    FOR UPDATE
                    """;
                int apptDocId, apptPatId, patUserId, tokenNum;
                java.sql.Date apptDate;
                String oldStatus, docName;
                Timestamp startedAtTs;
                try (PreparedStatement ps = conn.prepareStatement(fetchSql)) {
                    ps.setInt(1, appointmentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return false;
                        apptDocId = rs.getInt("doctor_id");
                        if (apptDocId != doctorId) {
                            throw new SecurityException("Only the assigned doctor can update this queue.");
                        }
                        apptPatId = rs.getInt("patient_id");
                        patUserId = rs.getInt("patient_user_id");
                        tokenNum = rs.getInt("token_number");
                        apptDate = rs.getDate("appointment_date");
                        oldStatus = rs.getString("status");
                        docName = rs.getString("doctor_name");
                        startedAtTs = rs.getTimestamp("consultation_started_at");
                    }
                }

                String newApptStatus;
                String newQueueStatus;
                switch (action.toUpperCase()) {
                    case "START" -> { newApptStatus = "IN_CONSULTATION"; newQueueStatus = "IN_CONSULTATION"; }
                    case "COMPLETE" -> { newApptStatus = "COMPLETED"; newQueueStatus = "COMPLETED"; }
                    case "NO_SHOW" -> { newApptStatus = "NO_SHOW"; newQueueStatus = "NO_SHOW"; }
                    default -> throw new IllegalArgumentException("Unsupported queue action: " + action);
                }

                // Ensure only 1 IN_CONSULTATION token per doctor session at a time
                if ("IN_CONSULTATION".equals(newQueueStatus)) {
                    String checkBusy = "SELECT 1 FROM queue_tokens WHERE doctor_id = ? AND session_date = ? AND queue_status = 'IN_CONSULTATION' AND appointment_id <> ?";
                    try (PreparedStatement ps = conn.prepareStatement(checkBusy)) {
                        ps.setInt(1, doctorId);
                        ps.setDate(2, apptDate);
                        ps.setInt(3, appointmentId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                throw new IllegalStateException("Complete the currently active consultation before starting the next token.");
                            }
                        }
                    }
                }

                Timestamp nowTs = Timestamp.valueOf(nowIst());
                String updApptSql = switch (newApptStatus) {
                    case "IN_CONSULTATION" -> "UPDATE appointments SET status = ?, consultation_started_at = COALESCE(consultation_started_at, ?), doctor_notes = COALESCE(?, doctor_notes) WHERE appointment_id = ?";
                    case "COMPLETED" -> "UPDATE appointments SET status = ?, consultation_started_at = COALESCE(consultation_started_at, ?), consultation_ended_at = ?, doctor_notes = COALESCE(?, doctor_notes) WHERE appointment_id = ?";
                    default -> "UPDATE appointments SET status = ?, doctor_notes = COALESCE(?, doctor_notes) WHERE appointment_id = ?";
                };
                try (PreparedStatement ps = conn.prepareStatement(updApptSql)) {
                    ps.setString(1, newApptStatus);
                    if ("IN_CONSULTATION".equals(newApptStatus)) {
                        ps.setTimestamp(2, nowTs);
                        ps.setString(3, notes);
                        ps.setInt(4, appointmentId);
                    } else if ("COMPLETED".equals(newApptStatus)) {
                        Timestamp st = startedAtTs != null ? startedAtTs : nowTs;
                        ps.setTimestamp(2, st);
                        ps.setTimestamp(3, nowTs);
                        ps.setString(4, notes);
                        ps.setInt(5, appointmentId);
                    } else {
                        ps.setString(2, notes);
                        ps.setInt(3, appointmentId);
                    }
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE queue_tokens SET queue_status = ? WHERE appointment_id = ?")) {
                    ps.setString(1, newQueueStatus);
                    ps.setInt(2, appointmentId);
                    ps.executeUpdate();
                }

                SmartQueueDAO smartQueue = new SmartQueueDAO();
                if ("IN_CONSULTATION".equals(newApptStatus)) {
                    smartQueue.evaluateDelayCompensationInTx(conn, appointmentId, nowTs);
                } else if ("COMPLETED".equals(newApptStatus)) {
                    Timestamp st = startedAtTs != null ? startedAtTs : nowTs;
                    int durMins = (int) Math.max(1, ChronoUnit.MINUTES.between(st.toLocalDateTime(), nowTs.toLocalDateTime()));
                    try (PreparedStatement cPs = conn.prepareStatement(
                            "INSERT INTO consultation_logs (appointment_id, doctor_id, patient_id, actual_duration_minutes, notes, started_at, ended_at) VALUES (?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE actual_duration_minutes = VALUES(actual_duration_minutes), notes = COALESCE(VALUES(notes), notes), ended_at = VALUES(ended_at)")) {
                        cPs.setInt(1, appointmentId);
                        cPs.setInt(2, doctorId);
                        cPs.setInt(3, apptPatId);
                        cPs.setInt(4, durMins);
                        cPs.setString(5, notes);
                        cPs.setTimestamp(6, st);
                        cPs.setTimestamp(7, nowTs);
                        cPs.executeUpdate();
                    }
                }
                smartQueue.recalculateDoctorDateQueue(conn, doctorId, apptDate.toLocalDate());

                insertTokenHistory(conn, appointmentId, apptPatId, doctorId, apptDate.toLocalDate(), tokenNum, newApptStatus,
                        notes != null && !notes.isBlank() ? notes : ("Doctor action: " + newApptStatus));
                insertHistory(conn, appointmentId, oldStatus, newApptStatus, doctorUserId,
                        notes != null && !notes.isBlank() ? notes : ("Doctor action: " + newApptStatus));

                String tokStr = String.format("%03d", tokenNum);
                if ("COMPLETED".equals(newApptStatus)) {
                    insertNotification(conn, patUserId, "CONSULTATION_COMPLETED",
                            "Consultation Completed (Token #" + tokStr + ")",
                            "Your visit with " + docName + " on " + apptDate + " is completed.",
                            "docslot");
                } else if ("NO_SHOW".equals(newApptStatus)) {
                    insertNotification(conn, patUserId, "APPOINTMENT_CANCELLED",
                            "Marked as No Show (Token #" + tokStr + ")",
                            "You missed your appointment with " + docName + " on " + apptDate + ". No rebooking credit applies.",
                            "docslot");
                }

                // Notify next waiting patient when consultation starts or completes
                if ("IN_CONSULTATION".equals(newQueueStatus) || "COMPLETED".equals(newQueueStatus)) {
                    String nextWaitSql = """
                        SELECT qt.token_number, p.user_id
                        FROM queue_tokens qt
                        JOIN appointments a ON qt.appointment_id = a.appointment_id
                        JOIN patients p ON a.patient_id = p.patient_id
                        WHERE qt.doctor_id = ? AND qt.session_date = ? AND qt.queue_status IN ('WAITING','CHECKED_IN')
                        ORDER BY qt.token_number ASC
                        LIMIT 1
                        """;
                    try (PreparedStatement nPs = conn.prepareStatement(nextWaitSql)) {
                        nPs.setInt(1, doctorId);
                        nPs.setDate(2, apptDate);
                        try (ResultSet nRs = nPs.executeQuery()) {
                            if (nRs.next()) {
                                String nextTok = String.format("%03d", nRs.getInt("token_number"));
                                insertNotification(conn, nRs.getInt("user_id"), "TOKEN_APPROACHING",
                                        "Your Turn is Next! (Token #" + nextTok + ")",
                                        "Queue moved for " + docName + ". Please be ready for consultation.",
                                        "docslot");
                            }
                        }
                    }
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

    public List<Map<String, Object>> listForPatient(int patientId) throws SQLException {
        runHousekeeping();
        String sql = baseSelect() + " WHERE a.patient_id = ? ORDER BY a.appointment_date DESC, a.time_slot DESC";
        return queryList(sql, patientId);
    }

    public List<Map<String, Object>> listForDoctor(int doctorId) throws SQLException {
        runHousekeeping();
        String sql = baseSelect() + " WHERE a.doctor_id = ? ORDER BY (a.appointment_date >= CURDATE()) DESC, a.appointment_date ASC, a.token_number ASC, a.time_slot ASC";
        return queryList(sql, doctorId);
    }

    public List<Map<String, Object>> listAll() throws SQLException {
        runHousekeeping();
        String sql = baseSelect() + " ORDER BY a.appointment_date DESC, a.time_slot DESC LIMIT 100";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) list.add(mapRow(rs));
        }
        return list;
    }

    public Map<String, Object> joinWaitingList(int patientId, int doctorId, LocalDate date, String preferredTime) throws SQLException {
        if (date.isBefore(todayIst())) {
            throw new IllegalArgumentException("Preferred date cannot be in the past.");
        }
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                String dupSql = """
                    SELECT waiting_id FROM waiting_list
                    WHERE patient_id = ? AND doctor_id = ? AND preferred_date = ?
                      AND offer_status IN ('WAITING','OFFERED')
                    LIMIT 1
                    """;
                try (PreparedStatement ps = conn.prepareStatement(dupSql)) {
                    ps.setInt(1, patientId);
                    ps.setInt(2, doctorId);
                    ps.setDate(3, java.sql.Date.valueOf(date));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            throw new IllegalStateException("You are already on the waiting list for this doctor on " + date + ".");
                        }
                    }
                }

                int nextPos = 1;
                String posSql = "SELECT COALESCE(MAX(queue_position), 0) + 1 FROM waiting_list WHERE doctor_id = ? AND preferred_date = ? FOR UPDATE";
                try (PreparedStatement ps = conn.prepareStatement(posSql)) {
                    ps.setInt(1, doctorId);
                    ps.setDate(2, java.sql.Date.valueOf(date));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) nextPos = rs.getInt(1);
                    }
                }

                String timeVal = (preferredTime == null || preferredTime.isBlank()) ? "ANY" : preferredTime.trim();
                String ins = """
                    INSERT INTO waiting_list (patient_id, doctor_id, preferred_date, preferred_time, queue_position, offer_status)
                    VALUES (?, ?, ?, ?, ?, 'WAITING')
                    """;
                int waitingId;
                try (PreparedStatement ps = conn.prepareStatement(ins, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, patientId);
                    ps.setInt(2, doctorId);
                    ps.setDate(3, java.sql.Date.valueOf(date));
                    ps.setString(4, timeVal);
                    ps.setInt(5, nextPos);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to join waiting list");
                        waitingId = keys.getInt(1);
                    }
                }
                conn.commit();

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("waitingId", waitingId);
                out.put("queuePosition", nextPos);
                out.put("preferredDate", date.toString());
                out.put("preferredTime", timeVal);
                out.put("offerStatus", "WAITING");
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

    public List<Map<String, Object>> listWaitingListForPatient(int patientId) throws SQLException {
        runHousekeeping();
        String sql = """
            SELECT w.*, du.full_name AS doctor_name, d.specialization
            FROM waiting_list w
            JOIN doctors d ON w.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE w.patient_id = ?
            ORDER BY w.created_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("waitingId", rs.getInt("waiting_id"));
                    m.put("doctorId", rs.getInt("doctor_id"));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("preferredDate", rs.getDate("preferred_date").toString());
                    m.put("preferredTime", rs.getString("preferred_time"));
                    m.put("queuePosition", rs.getInt("queue_position"));
                    m.put("offerStatus", rs.getString("offer_status"));
                    m.put("offeredSlotId", rs.getObject("offered_slot_id"));
                    m.put("offeredTimeSlot", rs.getString("offered_time_slot"));
                    m.put("offerExpiryTime", rs.getTimestamp("offer_expiry_time") != null ? rs.getTimestamp("offer_expiry_time").toString() : null);
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> acceptWaitlistOffer(int waitingId, int patientId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                String sql = """
                    SELECT w.*, du.full_name AS doctor_name, d.specialization, d.hospital_wing, d.consultation_fee
                    FROM waiting_list w
                    JOIN doctors d ON w.doctor_id = d.doctor_id
                    JOIN users du ON d.user_id = du.user_id
                    WHERE w.waiting_id = ? AND w.patient_id = ?
                    FOR UPDATE
                    """;
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, waitingId);
                    ps.setInt(2, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Waiting-list entry not found.");
                        String st = rs.getString("offer_status");
                        Timestamp exp = rs.getTimestamp("offer_expiry_time");
                        if (!"OFFERED".equals(st) || exp == null || !exp.toLocalDateTime().isAfter(nowIst())) {
                            throw new IllegalStateException("This waiting-list slot offer is no longer active or has expired.");
                        }

                        try (PreparedStatement upd = conn.prepareStatement(
                                "UPDATE waiting_list SET offer_status = 'ACCEPTED' WHERE waiting_id = ?")) {
                            upd.setInt(1, waitingId);
                            upd.executeUpdate();
                        }
                        conn.commit();

                        Map<String, Object> hold = new LinkedHashMap<>();
                        hold.put("waitingId", waitingId);
                        hold.put("slotId", rs.getInt("offered_slot_id"));
                        hold.put("doctorId", rs.getInt("doctor_id"));
                        hold.put("doctorName", rs.getString("doctor_name"));
                        hold.put("specialization", rs.getString("specialization"));
                        hold.put("hospitalWing", rs.getString("hospital_wing"));
                        hold.put("consultationFee", rs.getDouble("consultation_fee"));
                        hold.put("appointmentDate", rs.getDate("preferred_date").toString());
                        hold.put("timeSlot", rs.getString("offered_time_slot"));
                        hold.put("bookingFee", BOOKING_CHARGE_INR);
                        hold.put("totalPayable", BOOKING_CHARGE_INR);
                        hold.put("reservedUntil", exp.toString());
                        return hold;
                    }
                }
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

    public boolean declineWaitlistOffer(int waitingId, int patientId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                sweepExpiries(conn);

                String sql = "SELECT * FROM waiting_list WHERE waiting_id = ? AND patient_id = ? FOR UPDATE";
                int doctorId;
                LocalDate date;
                Integer slotId;
                String timeSlot;
                String status;
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, waitingId);
                    ps.setInt(2, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return false;
                        doctorId = rs.getInt("doctor_id");
                        date = rs.getDate("preferred_date").toLocalDate();
                        slotId = rs.getObject("offered_slot_id") != null ? rs.getInt("offered_slot_id") : null;
                        timeSlot = rs.getString("offered_time_slot");
                        status = rs.getString("offer_status");
                    }
                }

                String nextStatus = "OFFERED".equals(status) ? "REJECTED" : "CANCELLED";
                try (PreparedStatement upd = conn.prepareStatement("UPDATE waiting_list SET offer_status = ? WHERE waiting_id = ?")) {
                    upd.setString(1, nextStatus);
                    upd.setInt(2, waitingId);
                    upd.executeUpdate();
                }

                if ("OFFERED".equals(status) && slotId != null) {
                    try (PreparedStatement rel = conn.prepareStatement(
                            "UPDATE appointment_slots SET slot_status = 'AVAILABLE', reserved_by_patient_id = NULL, reserved_until = NULL WHERE slot_id = ?")) {
                        rel.setInt(1, slotId);
                        rel.executeUpdate();
                    }
                    offerSlotToNextWaiter(conn, slotId, doctorId, date, timeSlot);
                }

                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<Map<String, Object>> listCreditsForPatient(int patientId) throws SQLException {
        runHousekeeping();
        String sql = """
            SELECT rc.*, du.full_name AS doctor_name, d.specialization,
                   oa.appointment_date AS orig_date, oa.time_slot AS orig_time, oa.token_number AS orig_token,
                   ua.appointment_date AS used_date, ua.time_slot AS used_time, ua.token_number AS used_token,
                   udoc.full_name AS used_doctor_name
            FROM rebooking_credits rc
            JOIN doctors d ON rc.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            JOIN appointments oa ON rc.original_appointment_id = oa.appointment_id
            LEFT JOIN appointments ua ON rc.used_for_appointment_id = ua.appointment_id
            LEFT JOIN doctors udoc_tbl ON ua.doctor_id = udoc_tbl.doctor_id
            LEFT JOIN users udoc ON udoc_tbl.user_id = udoc.user_id
            WHERE rc.patient_id = ?
            ORDER BY (rc.credit_status = 'AVAILABLE') DESC, rc.created_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    int origApptId = rs.getInt("original_appointment_id");
                    Integer origTok = rs.getObject("orig_token") != null ? rs.getInt("orig_token") : null;
                    Integer usedApptId = rs.getObject("used_for_appointment_id") != null ? rs.getInt("used_for_appointment_id") : null;
                    Integer usedTok = rs.getObject("used_token") != null ? rs.getInt("used_token") : null;
                    LocalDate cancelDate = rs.getDate("cancellation_date").toLocalDate();

                    m.put("creditId", rs.getInt("credit_id"));
                    m.put("creditCode", rs.getString("credit_code"));
                    m.put("originalAppointmentId", origApptId);
                    m.put("originalAppointmentCode", formatAppCode(origApptId));
                    m.put("origTokenNumber", origTok);
                    m.put("origTokenCode", formatTokenCode(origTok));
                    m.put("doctorId", rs.getInt("doctor_id"));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("creditAmount", rs.getDouble("credit_amount"));
                    m.put("usageLimit", rs.getInt("usage_limit"));
                    m.put("cancellationDate", cancelDate.toString());
                    m.put("origDate", rs.getDate("orig_date").toString());
                    m.put("origTime", rs.getString("orig_time"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    m.put("expiresAt", rs.getTimestamp("expires_at").toString());
                    m.put("validUntilDisplay", "11:59:59 PM on " + cancelDate + " (Asia/Kolkata)");
                    m.put("creditStatus", rs.getString("credit_status"));
                    m.put("usedForAppointmentId", usedApptId);
                    m.put("usedForAppointmentCode", usedApptId != null ? formatAppCode(usedApptId) : null);
                    m.put("usedDoctorName", rs.getString("used_doctor_name"));
                    m.put("usedDate", rs.getDate("used_date") != null ? rs.getDate("used_date").toString() : null);
                    m.put("usedTime", rs.getString("used_time"));
                    m.put("usedToken", usedTok);
                    m.put("usedTokenCode", formatTokenCode(usedTok));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> getRebookOptions(int creditId, int patientId) throws SQLException {
        runHousekeeping();
        String sql = """
            SELECT rc.*, d.specialization, du.full_name AS doctor_name
            FROM rebooking_credits rc
            JOIN doctors d ON rc.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE rc.credit_id = ? AND rc.patient_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, creditId);
            ps.setInt(2, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String status = rs.getString("credit_status");
                String creditCode = rs.getString("credit_code");
                LocalDate cancelDate = rs.getDate("cancellation_date").toLocalDate();
                Timestamp expTs = rs.getTimestamp("expires_at");
                if (!"AVAILABLE".equals(status)) {
                    throw new IllegalStateException("Credit " + creditCode + " is " + status + " and cannot be reused.");
                }
                if (!todayIst().equals(cancelDate) || !expTs.toLocalDateTime().isAfter(nowIst())) {
                    throw new IllegalStateException("Same-day rebooking expired: credit " + creditCode + " was only valid on " + cancelDate + " until 11:59:59 PM IST.");
                }

                // Require verified OTP before showing same-day slots
                String otpSql = """
                    SELECT created_at FROM otp_verifications
                    WHERE patient_id = ? AND credit_id = ? AND verified = TRUE
                    ORDER BY otp_id DESC LIMIT 1
                    """;
                try (PreparedStatement oPs = conn.prepareStatement(otpSql)) {
                    oPs.setInt(1, patientId);
                    oPs.setInt(2, creditId);
                    try (ResultSet oRs = oPs.executeQuery()) {
                        if (!oRs.next() || oRs.getTimestamp("created_at").toLocalDateTime().plusMinutes(30).isBefore(nowIst())) {
                            throw new SecurityException("Please complete mobile OTP verification before viewing same-day rebooking slots.");
                        }
                    }
                }

                int origDocId = rs.getInt("doctor_id");
                String spec = rs.getString("specialization");
                String docName = rs.getString("doctor_name");

                List<Map<String, Object>> sameDocOptions = new ArrayList<>();
                List<Map<String, Object>> sameDocSlots = getAvailableSlots(origDocId, cancelDate, patientId).stream()
                        .filter(s -> Boolean.TRUE.equals(s.get("available")))
                        .toList();
                if (!sameDocSlots.isEmpty()) {
                    Map<String, Object> docInfo = new DoctorDAO().findByDoctorId(origDocId);
                    sameDocOptions.add(Map.of(
                            "doctorId", origDocId,
                            "doctorName", docName,
                            "specialization", spec,
                            "consultationFee", docInfo != null ? docInfo.get("consultationFee") : 500.0,
                            "hospitalWing", docInfo != null ? docInfo.get("hospitalWing") : "Main Wing",
                            "date", cancelDate.toString(),
                            "slots", sameDocSlots));
                }

                List<Map<String, Object>> otherDoctorOptions = new ArrayList<>();
                List<Map<String, Object>> allDocs = new DoctorDAO().searchDoctors(null, null, true);
                for (Map<String, Object> peer : allDocs) {
                    int peerId = (Integer) peer.get("doctorId");
                    if (peerId == origDocId) continue;
                    List<Map<String, Object>> daySlots = getAvailableSlots(peerId, cancelDate, patientId).stream()
                            .filter(s -> Boolean.TRUE.equals(s.get("available")))
                            .toList();
                    if (!daySlots.isEmpty()) {
                        otherDoctorOptions.add(Map.of(
                                "doctorId", peerId,
                                "doctorName", peer.get("fullName"),
                                "specialization", peer.get("specialization"),
                                "consultationFee", peer.get("consultationFee"),
                                "hospitalWing", peer.get("hospitalWing"),
                                "date", cancelDate.toString(),
                                "slots", daySlots));
                    }
                }

                Map<String, Object> out = new LinkedHashMap<>();
                out.put("creditId", creditId);
                out.put("creditCode", creditCode);
                out.put("originalDoctorId", origDocId);
                out.put("originalDoctorName", docName);
                out.put("specialization", spec);
                out.put("sameDayDate", cancelDate.toString());
                out.put("expiresAt", expTs.toString());
                out.put("validUntilDisplay", "11:59:59 PM on " + cancelDate + " (Asia/Kolkata)");
                out.put("sameDoctorAvailable", !sameDocOptions.isEmpty());
                out.put("sameDoctorOptions", sameDocOptions);
                out.put("otherDoctorOptions", otherDoctorOptions);
                out.put("sameSpecializationOptions", otherDoctorOptions.stream()
                        .filter(o -> spec.equalsIgnoreCase(String.valueOf(o.get("specialization")))).toList());
                return out;
            }
        }
    }

    public List<Map<String, Object>> listPaymentsForPatient(int patientId) throws SQLException {
        String sql = """
            SELECT p.*, a.appointment_date, a.time_slot, a.token_number, a.status AS appointment_status,
                   du.full_name AS doctor_name, d.specialization
            FROM payments p
            LEFT JOIN appointments a ON p.appointment_id = a.appointment_id
            LEFT JOIN doctors d ON a.doctor_id = d.doctor_id
            LEFT JOIN users du ON d.user_id = du.user_id
            WHERE p.patient_id = ?
            ORDER BY p.payment_date DESC, p.payment_id DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    Integer apptId = rs.getObject("appointment_id") != null ? rs.getInt("appointment_id") : null;
                    Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
                    m.put("paymentId", rs.getInt("payment_id"));
                    m.put("appointmentId", apptId);
                    m.put("appointmentCode", apptId != null ? formatAppCode(apptId) : null);
                    m.put("amount", rs.getDouble("amount"));
                    m.put("paymentMethod", rs.getString("payment_method"));
                    m.put("paymentOrderRef", rs.getString("payment_order_ref"));
                    m.put("transactionReference", rs.getString("transaction_reference"));
                    m.put("gatewayMode", rs.getString("gateway_mode"));
                    m.put("paymentStatus", rs.getString("payment_status"));
                    m.put("failureReason", rs.getString("failure_reason"));
                    m.put("paymentDate", rs.getTimestamp("payment_date").toString());
                    m.put("appointmentDate", rs.getDate("appointment_date") != null ? rs.getDate("appointment_date").toString() : null);
                    m.put("timeSlot", rs.getString("time_slot"));
                    m.put("tokenNumber", tok);
                    m.put("tokenCode", formatTokenCode(tok));
                    m.put("appointmentStatus", rs.getString("appointment_status"));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> listTokenHistoryForPatient(int patientId) throws SQLException {
        String sql = """
            SELECT ath.*, a.time_slot, a.payment_status, du.full_name AS doctor_name, d.specialization
            FROM appointment_token_history ath
            JOIN appointments a ON ath.appointment_id = a.appointment_id
            JOIN doctors d ON ath.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE ath.patient_id = ?
            ORDER BY ath.recorded_at DESC, ath.token_history_id DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    int apptId = rs.getInt("appointment_id");
                    m.put("tokenHistoryId", rs.getInt("token_history_id"));
                    m.put("appointmentId", apptId);
                    m.put("appointmentCode", formatAppCode(apptId));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("sessionDate", rs.getDate("session_date").toString());
                    m.put("timeSlot", rs.getString("time_slot"));
                    m.put("tokenNumber", rs.getInt("token_number"));
                    m.put("tokenCode", rs.getString("token_code"));
                    m.put("status", rs.getString("status"));
                    m.put("paymentStatus", rs.getString("payment_status"));
                    m.put("note", rs.getString("note"));
                    m.put("recordedAt", rs.getTimestamp("recorded_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> getDoctorQueueSummary(int doctorId) throws SQLException {
        runHousekeeping();
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            List<Map<String, Object>> todayQueue = queryList(
                    baseSelect() + " WHERE a.doctor_id = ? AND a.appointment_date = CURDATE() ORDER BY a.token_number ASC, a.time_slot ASC",
                    doctorId);
            List<Map<String, Object>> allAppts = queryList(
                    baseSelect() + " WHERE a.doctor_id = ? ORDER BY (a.appointment_date >= CURDATE()) DESC, a.appointment_date ASC, a.token_number ASC",
                    doctorId);

            int currentServing = 0;
            int nextToken = 0;
            for (Map<String, Object> a : todayQueue) {
                String qs = String.valueOf(a.get("queueStatus"));
                int tok = a.get("tokenNumber") != null ? (Integer) a.get("tokenNumber") : 0;
                if ("IN_CONSULTATION".equals(qs) && currentServing == 0) currentServing = tok;
                if (("WAITING".equals(qs) || "CHECKED_IN".equals(qs)) && nextToken == 0) nextToken = tok;
            }

            Map<String, Object> docInfo = new DoctorDAO().findByDoctorId(doctorId);

            int waitlistCount = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM waiting_list WHERE doctor_id = ? AND preferred_date >= CURDATE() AND offer_status IN ('WAITING','OFFERED')")) {
                ps.setInt(1, doctorId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) waitlistCount = rs.getInt(1);
                }
            }

            out.put("doctor", docInfo);
            out.put("todayQueue", todayQueue);
            out.put("allAppointments", allAppts);
            out.put("currentlyServingToken", currentServing);
            out.put("nextPatientToken", nextToken);
            out.put("waitingListCount", waitlistCount);
            out.put("totalBooked", allAppts.stream().filter(a -> !"CANCELLED".equals(a.get("status"))).count());
            out.put("cancelledCount", allAppts.stream().filter(a -> "CANCELLED".equals(a.get("status"))).count());
            out.put("completedCount", allAppts.stream().filter(a -> "COMPLETED".equals(a.get("status"))).count());
        }
        return out;
    }

    private void insertTokenHistory(Connection conn, int apptId, int patientId, int doctorId, LocalDate sessionDate, int tokenNumber, String status, String note) throws SQLException {
        String sql = "INSERT INTO appointment_token_history (appointment_id, patient_id, doctor_id, session_date, token_number, token_code, status, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, apptId);
            ps.setInt(2, patientId);
            ps.setInt(3, doctorId);
            ps.setDate(4, java.sql.Date.valueOf(sessionDate));
            ps.setInt(5, tokenNumber);
            ps.setString(6, formatTokenCode(tokenNumber));
            ps.setString(7, status);
            ps.setString(8, note);
            ps.executeUpdate();
        }
    }

    private void insertHistory(Connection conn, int apptId, String oldStatus, String newStatus, Integer userId, String note) throws SQLException {
        String sql = "INSERT INTO appointment_status_history (appointment_id, old_status, new_status, changed_by_user_id, note) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, apptId);
            ps.setString(2, oldStatus);
            ps.setString(3, newStatus);
            if (userId != null) ps.setInt(4, userId); else ps.setNull(4, Types.INTEGER);
            ps.setString(5, note);
            ps.executeUpdate();
        }
    }

    private void insertNotification(Connection conn, int userId, String type, String title, String message, String module) throws SQLException {
        String sql = "INSERT INTO notifications (user_id, type, title, message, is_read, reference_module) VALUES (?, ?, ?, ?, FALSE, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, type);
            ps.setString(3, title);
            ps.setString(4, message);
            ps.setString(5, module);
            ps.executeUpdate();
        }
    }

    private List<Map<String, Object>> queryList(String sql, int id) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapRow(rs));
            }
        }
        return list;
    }

    private String baseSelect() {
        return """
            SELECT a.*,
                   pu.full_name AS patient_name, pu.phone AS patient_phone, p.blood_group AS patient_blood_group,
                   du.full_name AS doctor_name, d.specialization, d.department, d.hospital_wing, d.consultation_fee,
                   d.live_status AS doctor_live_status, d.delay_minutes AS doctor_delay_minutes, d.status_note AS doctor_status_note,
                   qt.queue_status, pay.transaction_reference, pay.payment_method,
                   qr.is_used AS qr_used, qr.checkin_method,
                   vc.consultation_id AS video_consultation_id, vc.meeting_reference, vc.consultation_status AS video_status,
                   vc.patient_in_waiting_room, vc.patient_consent_accepted, vc.doctor_joined, vc.patient_joined,
                   vc.scheduled_start_time AS video_scheduled_at, vc.expires_at AS video_expires_at,
                   vc.actual_start_time AS video_started_at, vc.actual_end_time AS video_ended_at,
                   dc.compensation_code, dc.benefit_amount AS compensation_amount, dc.status AS compensation_status, dc.verified_delay_minutes
            FROM appointments a
            JOIN patients p ON a.patient_id = p.patient_id
            JOIN users pu ON p.user_id = pu.user_id
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            LEFT JOIN queue_tokens qt ON a.appointment_id = qt.appointment_id
            LEFT JOIN payments pay ON a.appointment_id = pay.appointment_id
            LEFT JOIN appointment_qr qr ON a.appointment_id = qr.appointment_id
            LEFT JOIN video_consultations vc ON a.appointment_id = vc.appointment_id
            LEFT JOIN delay_compensation dc ON a.appointment_id = dc.appointment_id
            """;
    }

    private Map<String, Object> mapRow(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        int apptId = rs.getInt("appointment_id");
        m.put("appointmentId", apptId);
        m.put("appointmentCode", formatAppCode(apptId));
        m.put("patientId", rs.getInt("patient_id"));
        m.put("doctorId", rs.getInt("doctor_id"));
        m.put("slotId", rs.getObject("slot_id"));
        Integer tok = rs.getObject("token_number") != null ? rs.getInt("token_number") : null;
        m.put("tokenNumber", tok);
        m.put("tokenCode", formatTokenCode(tok));
        m.put("tokenFormatted", tok != null ? String.valueOf(tok) : "—");
        m.put("appointmentDate", rs.getDate("appointment_date").toString());
        m.put("timeSlot", rs.getString("time_slot"));
        m.put("priority", rs.getString("priority"));
        m.put("consultationType", rs.getString("consultation_type"));
        m.put("reason", rs.getString("reason"));
        m.put("bookingAmount", rs.getDouble("booking_amount"));
        m.put("paymentStatus", rs.getString("payment_status"));
        m.put("transactionReference", rs.getString("transaction_reference"));
        m.put("paymentMethod", rs.getString("payment_method"));
        m.put("status", rs.getString("status"));
        m.put("queueStatus", rs.getString("queue_status") != null ? rs.getString("queue_status") : rs.getString("status"));
        m.put("checkedInAt", rs.getTimestamp("checked_in_at") != null ? rs.getTimestamp("checked_in_at").toString() : null);
        m.put("consultationStartedAt", rs.getTimestamp("consultation_started_at") != null ? rs.getTimestamp("consultation_started_at").toString() : null);
        m.put("consultationEndedAt", rs.getTimestamp("consultation_ended_at") != null ? rs.getTimestamp("consultation_ended_at").toString() : null);
        m.put("doctorNotes", rs.getString("doctor_notes"));
        m.put("patientName", rs.getString("patient_name"));
        m.put("patientPhone", rs.getString("patient_phone"));
        m.put("patientBloodGroup", rs.getString("patient_blood_group"));
        m.put("doctorName", rs.getString("doctor_name"));
        m.put("specialization", rs.getString("specialization"));
        m.put("department", rs.getString("department"));
        m.put("hospitalWing", rs.getString("hospital_wing"));
        m.put("consultationFee", rs.getDouble("consultation_fee"));
        m.put("doctorLiveStatus", rs.getString("doctor_live_status"));
        m.put("doctorDelayMinutes", rs.getInt("doctor_delay_minutes"));
        m.put("doctorStatusNote", rs.getString("doctor_status_note"));
        m.put("qrUsed", rs.getBoolean("qr_used"));
        m.put("checkinMethod", rs.getString("checkin_method"));
        m.put("meetingReference", rs.getString("meeting_reference"));
        m.put("videoConsultationId", rs.getObject("video_consultation_id"));
        m.put("videoStatus", rs.getString("video_status"));
        m.put("patientInWaitingRoom", rs.getBoolean("patient_in_waiting_room"));
        m.put("patientConsentAccepted", rs.getBoolean("patient_consent_accepted"));
        m.put("doctorJoined", rs.getBoolean("doctor_joined"));
        m.put("patientJoined", rs.getBoolean("patient_joined"));
        m.put("videoExpiresAt", rs.getTimestamp("video_expires_at") != null ? rs.getTimestamp("video_expires_at").toString() : null);
        m.put("videoStartedAt", rs.getTimestamp("video_started_at") != null ? rs.getTimestamp("video_started_at").toString() : null);
        m.put("videoEndedAt", rs.getTimestamp("video_ended_at") != null ? rs.getTimestamp("video_ended_at").toString() : null);
        if ("VIDEO".equals(rs.getString("consultation_type")) && rs.getTimestamp("video_scheduled_at") != null) {
            LocalDateTime schedDt = rs.getTimestamp("video_scheduled_at").toLocalDateTime();
            LocalDateTime now = nowIst();
            LocalDateTime expDt = rs.getTimestamp("video_expires_at") != null
                    ? rs.getTimestamp("video_expires_at").toLocalDateTime()
                    : schedDt.plusMinutes(90);
            String st = rs.getString("status");
            String vSt = rs.getString("video_status");
            boolean activeStatus = !"CANCELLED".equals(st) && !"COMPLETED".equals(st) && !"NO_SHOW".equals(st)
                    && !"CANCELLED".equals(vSt) && !"COMPLETED".equals(vSt) && !"EXPIRED".equals(vSt) && !"FAILED".equals(vSt);
            boolean withinWin = !now.isBefore(schedDt.minusMinutes(15)) && !now.isAfter(expDt);
            m.put("videoJoinWindowOpen", activeStatus && withinWin);
            m.put("videoJoinWindowOpensAt", schedDt.minusMinutes(15).toString().replace('T', ' '));
        }
        m.put("compensationCode", rs.getString("compensation_code"));
        m.put("compensationAmount", rs.getObject("compensation_amount"));
        m.put("compensationStatus", rs.getString("compensation_status"));
        m.put("verifiedDelayMinutes", rs.getObject("verified_delay_minutes"));
        m.put("createdAt", rs.getTimestamp("created_at").toString());
        return m;
    }
}
