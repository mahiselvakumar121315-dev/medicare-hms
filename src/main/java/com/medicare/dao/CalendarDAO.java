package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * JDBC DAO for Smart Interactive Dashboard Calendar.
 * Strictly scopes events to authenticated server-side ownership (patientId, doctorId, donorId, or ADMIN summary).
 */
public class CalendarDAO {

    public Map<String, Object> getCalendarEvents(int userId, String role, Integer patientId,
                                                  Integer doctorId, Integer donorId,
                                                  LocalDate startDate, LocalDate endDate) throws SQLException {
        if (endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("End date cannot be earlier than start date.");
        }
        if (ChronoUnit.DAYS.between(startDate, endDate) > 93) {
            throw new IllegalArgumentException("Calendar range cannot exceed 93 days.");
        }

        List<Map<String, Object>> events = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection()) {
            switch (role) {
                case "PATIENT" -> {
                    if (patientId != null) {
                        appendPatientAppointments(conn, patientId, startDate, endDate, events);
                        appendPatientMedicines(conn, patientId, startDate, endDate, events);
                        appendPatientWaitingOffers(conn, patientId, startDate, endDate, events);
                    }
                }
                case "DOCTOR" -> {
                    if (doctorId != null) {
                        appendDoctorAppointments(conn, doctorId, startDate, endDate, events);
                        appendDoctorSchedules(conn, doctorId, startDate, endDate, events);
                    }
                }
                case "DONOR" -> {
                    if (donorId != null) {
                        appendDonorCalendar(conn, donorId, startDate, endDate, events);
                        appendDonorAcceptedRequests(conn, donorId, startDate, endDate, events);
                    }
                }
                case "ADMIN", "RECEPTIONIST" -> appendFacilityOverview(conn, startDate, endDate, events);
            }
        }

        events.sort(Comparator.comparing((Map<String, Object> e) -> String.valueOf(e.get("eventDate")))
                .thenComparing(e -> String.valueOf(e.getOrDefault("timeLabel", "00:00"))));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", role);
        out.put("startDate", startDate.toString());
        out.put("endDate", endDate.toString());
        out.put("todayDate", LocalDate.now(DBConfig.getAppZoneId()).toString());
        out.put("events", events);
        out.put("summary", buildSummary(events));
        return out;
    }

    private void appendPatientAppointments(Connection conn, int patientId, LocalDate start, LocalDate end,
                                           List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT a.appointment_id, a.token_number, a.appointment_date, a.time_slot,
                   a.consultation_type, a.status, d.specialization, u.full_name AS doctor_name
            FROM appointments a
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users u ON d.user_id = u.user_id
            WHERE a.patient_id = ?
              AND a.appointment_date BETWEEN ? AND ?
            ORDER BY a.appointment_date, a.time_slot
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setDate(2, java.sql.Date.valueOf(start));
            ps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int apptId = rs.getInt("appointment_id");
                    int tokNum = rs.getInt("token_number");
                    String tokCode = rs.wasNull() ? "TBD" : String.format("TKN-%03d", 100 + tokNum);
                    String apptCode = String.format("APP-%04d", 1000 + apptId);
                    String status = rs.getString("status");
                    String type = rs.getString("consultation_type");
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "APPT-" + apptId);
                    ev.put("category", "APPOINTMENT");
                    ev.put("eventDate", rs.getDate("appointment_date").toString());
                    ev.put("timeLabel", rs.getString("time_slot"));
                    ev.put("title", ("VIDEO".equals(type) ? "Video Consult: " : "Visit: ") + rs.getString("doctor_name"));
                    ev.put("subtitle", rs.getString("specialization") + " • " + tokCode + " • " + status);
                    ev.put("status", status);
                    ev.put("consultationType", type);
                    ev.put("colorKey", "CANCELLED".equals(status) || "NO_SHOW".equals(status) ? "red" : ("VIDEO".equals(type) ? "purple" : "blue"));
                    ev.put("navigateRoute", "docslot");
                    ev.put("navigateTab", "VIDEO".equals(type) ? "video" : "tracker");
                    ev.put("referenceCode", apptCode);
                    events.add(ev);
                }
            }
        }
    }

    private void appendPatientMedicines(Connection conn, int patientId, LocalDate start, LocalDate end,
                                        List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT s.schedule_id, m.medicine_name, m.dosage, m.instructions,
                   TIME_FORMAT(s.scheduled_time, '%H:%i') AS sched_time, s.time_label,
                   s.start_date, s.end_date
            FROM medicine_schedules s
            JOIN medicines m ON s.medicine_id = m.medicine_id
            WHERE s.patient_id = ?
              AND s.is_active = TRUE
              AND s.start_date <= ?
              AND s.end_date >= ?
            ORDER BY s.scheduled_time
            """;
        // Preload logged doses in window for exact status rendering
        Map<String, String> doseStatusMap = new HashMap<>();
        String logSql = """
            SELECT schedule_id, log_date, status
            FROM medicine_logs
            WHERE patient_id = ? AND log_date BETWEEN ? AND ?
            """;
        try (PreparedStatement lps = conn.prepareStatement(logSql)) {
            lps.setInt(1, patientId);
            lps.setDate(2, java.sql.Date.valueOf(start));
            lps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet lrs = lps.executeQuery()) {
                while (lrs.next()) {
                    doseStatusMap.put(lrs.getInt("schedule_id") + "_" + lrs.getDate("log_date").toString(), lrs.getString("status"));
                }
            }
        }

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setDate(2, java.sql.Date.valueOf(end));
            ps.setDate(3, java.sql.Date.valueOf(start));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int schedId = rs.getInt("schedule_id");
                    LocalDate sd = rs.getDate("start_date").toLocalDate();
                    LocalDate ed = rs.getDate("end_date").toLocalDate();
                    LocalDate cur = sd.isAfter(start) ? sd : start;
                    LocalDate cap = ed.isBefore(end) ? ed : end;
                    while (!cur.isAfter(cap)) {
                        String ds = cur.toString();
                        String status = doseStatusMap.getOrDefault(schedId + "_" + ds, "SCHEDULED");
                        Map<String, Object> ev = new LinkedHashMap<>();
                        ev.put("eventId", "MED-" + schedId + "-" + ds);
                        ev.put("category", "MEDICINE");
                        ev.put("eventDate", ds);
                        ev.put("timeLabel", rs.getString("sched_time"));
                        ev.put("title", rs.getString("medicine_name") + " (" + rs.getString("dosage") + ")");
                        ev.put("subtitle", (rs.getString("time_label") != null ? rs.getString("time_label") : "Dose") + " • " + status);
                        ev.put("status", status);
                        ev.put("colorKey", "TAKEN".equals(status) ? "green" : ("MISSED".equals(status) ? "red" : "teal"));
                        ev.put("navigateRoute", "meditrack");
                        events.add(ev);
                        cur = cur.plusDays(1);
                    }
                }
            }
        }
    }

    private void appendPatientWaitingOffers(Connection conn, int patientId, LocalDate start, LocalDate end,
                                            List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT w.waiting_id, w.preferred_date, w.preferred_time AS pref_time,
                   w.offer_status, u.full_name AS doctor_name
            FROM waiting_list w
            JOIN doctors d ON w.doctor_id = d.doctor_id
            JOIN users u ON d.user_id = u.user_id
            WHERE w.patient_id = ?
              AND w.preferred_date BETWEEN ? AND ?
              AND w.offer_status IN ('WAITING', 'OFFERED', 'ACCEPTED')
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setDate(2, java.sql.Date.valueOf(start));
            ps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "WAIT-" + rs.getInt("waiting_id"));
                    ev.put("category", "APPOINTMENT");
                    ev.put("eventDate", rs.getDate("preferred_date").toString());
                    ev.put("timeLabel", rs.getString("pref_time") != null ? rs.getString("pref_time") : "Waitlist");
                    ev.put("title", "Waitlist: " + rs.getString("doctor_name"));
                    ev.put("subtitle", "Slot recovery status: " + rs.getString("offer_status"));
                    ev.put("status", rs.getString("offer_status"));
                    ev.put("colorKey", "amber");
                    ev.put("navigateRoute", "docslot");
                    ev.put("navigateTab", "waitlist");
                    events.add(ev);
                }
            }
        }
    }

    private void appendDoctorAppointments(Connection conn, int doctorId, LocalDate start, LocalDate end,
                                          List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT a.appointment_id, a.token_number, a.appointment_date, a.time_slot,
                   a.consultation_type, a.status, u.full_name AS patient_name
            FROM appointments a
            JOIN patients p ON a.patient_id = p.patient_id
            JOIN users u ON p.user_id = u.user_id
            WHERE a.doctor_id = ?
              AND a.appointment_date BETWEEN ? AND ?
            ORDER BY a.appointment_date, a.time_slot
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, java.sql.Date.valueOf(start));
            ps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int apptId = rs.getInt("appointment_id");
                    int tokNum = rs.getInt("token_number");
                    String tokCode = rs.wasNull() ? "TBD" : String.format("TKN-%03d", 100 + tokNum);
                    String apptCode = String.format("APP-%04d", 1000 + apptId);
                    String status = rs.getString("status");
                    String type = rs.getString("consultation_type");
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "DOCAPPT-" + apptId);
                    ev.put("category", "APPOINTMENT");
                    ev.put("eventDate", rs.getDate("appointment_date").toString());
                    ev.put("timeLabel", rs.getString("time_slot"));
                    ev.put("title", tokCode + " • " + rs.getString("patient_name"));
                    ev.put("subtitle", ("VIDEO".equals(type) ? "Video Consultation" : "In-Person") + " • " + status);
                    ev.put("status", status);
                    ev.put("colorKey", "CANCELLED".equals(status) ? "red" : ("VIDEO".equals(type) ? "purple" : "blue"));
                    ev.put("navigateRoute", "docslot");
                    ev.put("referenceCode", apptCode);
                    events.add(ev);
                }
            }
        }
    }

    private void appendDoctorSchedules(Connection conn, int doctorId, LocalDate start, LocalDate end,
                                       List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT schedule_id, schedule_date, TIME_FORMAT(start_time, '%H:%i') AS st,
                   TIME_FORMAT(end_time, '%H:%i') AS et, schedule_type, note
            FROM doctor_schedule
            WHERE doctor_id = ? AND schedule_date BETWEEN ? AND ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            ps.setDate(2, java.sql.Date.valueOf(start));
            ps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String stype = rs.getString("schedule_type");
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "DOCSCHED-" + rs.getInt("schedule_id"));
                    ev.put("category", "SCHEDULE");
                    ev.put("eventDate", rs.getDate("schedule_date").toString());
                    ev.put("timeLabel", rs.getString("st") != null ? rs.getString("st") : "All Day");
                    ev.put("title", "Schedule: " + stype);
                    ev.put("subtitle", rs.getString("note") != null ? rs.getString("note") : ((rs.getString("st") != null ? rs.getString("st") + " - " + rs.getString("et") : "Clinic roster")));
                    ev.put("status", stype);
                    ev.put("colorKey", "LEAVE".equals(stype) ? "amber" : "teal");
                    ev.put("navigateRoute", "docslot");
                    events.add(ev);
                }
            }
        }
    }

    private void appendDonorCalendar(Connection conn, int donorId, LocalDate start, LocalDate end,
                                     List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT availability_id, available_date, TIME_FORMAT(start_time, '%H:%i') AS st,
                   TIME_FORMAT(end_time, '%H:%i') AS et, status, note
            FROM donor_availability
            WHERE donor_id = ? AND available_date BETWEEN ? AND ?
            ORDER BY available_date, start_time
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, donorId);
            ps.setDate(2, java.sql.Date.valueOf(start));
            ps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String st = rs.getString("status");
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "DONCAL-" + rs.getInt("availability_id"));
                    ev.put("category", "DONOR");
                    ev.put("eventDate", rs.getDate("available_date").toString());
                    ev.put("timeLabel", rs.getString("st") != null ? rs.getString("st") : "All Day");
                    ev.put("title", "Donor Availability: " + st);
                    ev.put("subtitle", (rs.getString("st") != null ? rs.getString("st") + "-" + rs.getString("et") + " • " : "") + (rs.getString("note") != null ? rs.getString("note") : "BloodLink Calendar"));
                    ev.put("status", st);
                    ev.put("colorKey", "AVAILABLE".equals(st) ? "green" : ("PAUSED".equals(st) ? "amber" : "red"));
                    ev.put("navigateRoute", "bloodlink");
                    events.add(ev);
                }
            }
        }
    }

    private void appendDonorAcceptedRequests(Connection conn, int donorId, LocalDate start, LocalDate end,
                                             List<Map<String, Object>> events) throws SQLException {
        String sql = """
            SELECT br.request_id, br.blood_group_needed, br.hospital_name, br.city, br.needed_by_date,
                   r.response_status
            FROM blood_request_responses r
            JOIN blood_requests br ON r.blood_request_id = br.request_id
            WHERE r.donor_id = ?
              AND r.response_status IN ('ACCEPTED', 'CONTACT_ALLOWED', 'FULFILLED')
              AND br.needed_by_date BETWEEN ? AND ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, donorId);
            ps.setDate(2, java.sql.Date.valueOf(start));
            ps.setDate(3, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "DONREQ-" + rs.getInt("request_id"));
                    ev.put("category", "DONOR");
                    ev.put("eventDate", rs.getDate("needed_by_date").toString());
                    ev.put("timeLabel", "Drive");
                    ev.put("title", "Blood Drive: " + rs.getString("blood_group_needed") + " @ " + rs.getString("hospital_name"));
                    ev.put("subtitle", rs.getString("city") + " • " + rs.getString("response_status"));
                    ev.put("status", rs.getString("response_status"));
                    ev.put("colorKey", "red");
                    ev.put("navigateRoute", "bloodlink");
                    events.add(ev);
                }
            }
        }
    }

    private void appendFacilityOverview(Connection conn, LocalDate start, LocalDate end,
                                        List<Map<String, Object>> events) throws SQLException {
        String apptSql = """
            SELECT appointment_date, COUNT(*) AS total_appts,
                   SUM(CASE WHEN consultation_type = 'VIDEO' THEN 1 ELSE 0 END) AS video_appts
            FROM appointments
            WHERE appointment_date BETWEEN ? AND ?
              AND status NOT IN ('CANCELLED')
            GROUP BY appointment_date
            ORDER BY appointment_date
            """;
        try (PreparedStatement ps = conn.prepareStatement(apptSql)) {
            ps.setDate(1, java.sql.Date.valueOf(start));
            ps.setDate(2, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int tot = rs.getInt("total_appts");
                    int vid = rs.getInt("video_appts");
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "ADM-APPT-" + rs.getDate("appointment_date"));
                    ev.put("category", "APPOINTMENT");
                    ev.put("eventDate", rs.getDate("appointment_date").toString());
                    ev.put("timeLabel", "OPD");
                    ev.put("title", tot + " Hospital Appointment(s)");
                    ev.put("subtitle", vid + " Video • " + (tot - vid) + " In-Person");
                    ev.put("status", "ACTIVE");
                    ev.put("colorKey", "blue");
                    ev.put("navigateRoute", "docslot");
                    events.add(ev);
                }
            }
        }

        String bloodSql = """
            SELECT request_id, blood_group_needed, hospital_name, city, needed_by_date, is_emergency, status
            FROM blood_requests
            WHERE needed_by_date BETWEEN ? AND ?
              AND status IN ('PENDING', 'NOTIFIED', 'ACCEPTED', 'CONTACT_ALLOWED')
            """;
        try (PreparedStatement ps = conn.prepareStatement(bloodSql)) {
            ps.setDate(1, java.sql.Date.valueOf(start));
            ps.setDate(2, java.sql.Date.valueOf(end));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("eventId", "ADM-BLD-" + rs.getInt("request_id"));
                    ev.put("category", "DONOR");
                    ev.put("eventDate", rs.getDate("needed_by_date").toString());
                    ev.put("timeLabel", rs.getBoolean("is_emergency") ? "URGENT" : "Blood");
                    ev.put("title", "Blood Needed (" + rs.getString("blood_group_needed") + ")");
                    ev.put("subtitle", rs.getString("hospital_name") + ", " + rs.getString("city"));
                    ev.put("status", rs.getString("status"));
                    ev.put("colorKey", "red");
                    ev.put("navigateRoute", "bloodlink");
                    events.add(ev);
                }
            }
        }
    }

    private Map<String, Integer> buildSummary(List<Map<String, Object>> events) {
        int appts = 0, meds = 0, donor = 0;
        for (Map<String, Object> ev : events) {
            String cat = String.valueOf(ev.get("category"));
            if ("APPOINTMENT".equals(cat) || "SCHEDULE".equals(cat)) appts++;
            else if ("MEDICINE".equals(cat)) meds++;
            else if ("DONOR".equals(cat)) donor++;
        }
        Map<String, Integer> summary = new LinkedHashMap<>();
        summary.put("totalEvents", events.size());
        summary.put("appointments", appts);
        summary.put("medicines", meds);
        summary.put("donor", donor);
        return summary;
    }
}
