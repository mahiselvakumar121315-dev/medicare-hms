package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

/**
 * JDBC DAO for MediTrack: Medicines, Schedules, Dose Logs, Refill Alerts, and Adherence Reports.
 */
public class MedicineDAO {

    public List<Map<String, Object>> listMedicines(int patientId) throws SQLException {
        String sql = """
            SELECT m.*,
                   GROUP_CONCAT(CONCAT(s.schedule_id, '|', TIME_FORMAT(s.scheduled_time, '%H:%i'), '|', s.time_label, '|', s.start_date, '|', s.end_date)
                                ORDER BY s.scheduled_time SEPARATOR ';') AS schedule_summary
            FROM medicines m
            LEFT JOIN medicine_schedules s ON m.medicine_id = s.medicine_id AND s.is_active = TRUE
            WHERE m.patient_id = ?
            GROUP BY m.medicine_id
            ORDER BY m.created_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    int stock = rs.getInt("stock_quantity");
                    int threshold = rs.getInt("refill_threshold");
                    m.put("medicineId", rs.getInt("medicine_id"));
                    m.put("patientId", rs.getInt("patient_id"));
                    m.put("medicineName", rs.getString("medicine_name"));
                    m.put("dosage", rs.getString("dosage"));
                    m.put("formType", rs.getString("form_type"));
                    m.put("frequency", rs.getString("frequency"));
                    m.put("instructions", rs.getString("instructions"));
                    m.put("stockQuantity", stock);
                    m.put("refillThreshold", threshold);
                    m.put("lowStock", stock <= threshold);
                    m.put("schedules", parseScheduleSummary(rs.getString("schedule_summary")));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public int addMedicineWithSchedules(int patientId, String name, String dosage, String formType,
                                        String frequency, String instructions, int stockQty,
                                        int refillThreshold, LocalDate startDate, LocalDate endDate,
                                        List<String> timings) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Prevent accidental duplicate medicine + overlapping schedule at same time
                String dupCheck = """
                    SELECT 1
                    FROM medicines m
                    JOIN medicine_schedules s ON m.medicine_id = s.medicine_id
                    WHERE m.patient_id = ?
                      AND LOWER(m.medicine_name) = LOWER(?)
                      AND LOWER(m.dosage) = LOWER(?)
                      AND s.is_active = TRUE
                      AND s.scheduled_time = ?
                      AND s.start_date <= ?
                      AND s.end_date >= ?
                    LIMIT 1
                    """;
                for (String t : timings) {
                    LocalTime lt = LocalTime.parse(t);
                    try (PreparedStatement ps = conn.prepareStatement(dupCheck)) {
                        ps.setInt(1, patientId);
                        ps.setString(2, name);
                        ps.setString(3, dosage);
                        ps.setTime(4, Time.valueOf(lt));
                        ps.setDate(5, java.sql.Date.valueOf(endDate));
                        ps.setDate(6, java.sql.Date.valueOf(startDate));
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                throw new IllegalStateException(
                                        "Duplicate schedule detected for " + name + " (" + dosage + ") at " + t);
                            }
                        }
                    }
                }

                String insertMed = """
                    INSERT INTO medicines (patient_id, medicine_name, dosage, form_type, frequency, instructions, stock_quantity, refill_threshold)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """;
                int medicineId;
                try (PreparedStatement ps = conn.prepareStatement(insertMed, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, patientId);
                    ps.setString(2, name);
                    ps.setString(3, dosage);
                    ps.setString(4, formType);
                    ps.setString(5, frequency);
                    ps.setString(6, instructions);
                    ps.setInt(7, stockQty);
                    ps.setInt(8, refillThreshold);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to create medicine");
                        medicineId = keys.getInt(1);
                    }
                }

                String insertSched = """
                    INSERT INTO medicine_schedules (medicine_id, patient_id, start_date, end_date, scheduled_time, time_label, is_active)
                    VALUES (?, ?, ?, ?, ?, ?, TRUE)
                    """;
                try (PreparedStatement ps = conn.prepareStatement(insertSched)) {
                    for (String t : timings) {
                        LocalTime lt = LocalTime.parse(t);
                        ps.setInt(1, medicineId);
                        ps.setInt(2, patientId);
                        ps.setDate(3, java.sql.Date.valueOf(startDate));
                        ps.setDate(4, java.sql.Date.valueOf(endDate));
                        ps.setTime(5, Time.valueOf(lt));
                        ps.setString(6, inferTimeLabel(lt));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                conn.commit();
                return medicineId;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                if (e instanceof IllegalStateException ise) throw ise;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<Map<String, Object>> getDailyTimeline(int patientId, LocalDate date) throws SQLException {
        String sql = """
            SELECT s.schedule_id, s.medicine_id, TIME_FORMAT(s.scheduled_time, '%H:%i') AS scheduled_time,
                   s.time_label, s.start_date, s.end_date,
                   m.medicine_name, m.dosage, m.form_type, m.instructions, m.stock_quantity, m.refill_threshold,
                   COALESCE(l.status, 'PENDING') AS dose_status,
                   l.logged_at, l.notes
            FROM medicine_schedules s
            JOIN medicines m ON s.medicine_id = m.medicine_id
            LEFT JOIN medicine_logs l ON s.schedule_id = l.schedule_id AND l.log_date = ?
            WHERE s.patient_id = ?
              AND s.is_active = TRUE
              AND s.start_date <= ?
              AND s.end_date >= ?
            ORDER BY s.scheduled_time ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            java.sql.Date sqlDate = java.sql.Date.valueOf(date);
            ps.setDate(1, sqlDate);
            ps.setInt(2, patientId);
            ps.setDate(3, sqlDate);
            ps.setDate(4, sqlDate);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    int stock = rs.getInt("stock_quantity");
                    int threshold = rs.getInt("refill_threshold");
                    m.put("scheduleId", rs.getInt("schedule_id"));
                    m.put("medicineId", rs.getInt("medicine_id"));
                    m.put("medicineName", rs.getString("medicine_name"));
                    m.put("dosage", rs.getString("dosage"));
                    m.put("formType", rs.getString("form_type"));
                    m.put("instructions", rs.getString("instructions"));
                    m.put("scheduledTime", rs.getString("scheduled_time"));
                    m.put("timeLabel", rs.getString("time_label"));
                    m.put("startDate", rs.getDate("start_date").toString());
                    m.put("endDate", rs.getDate("end_date").toString());
                    m.put("status", rs.getString("dose_status"));
                    m.put("stockQuantity", stock);
                    m.put("lowStock", stock <= threshold);
                    m.put("loggedAt", rs.getTimestamp("logged_at") != null ? rs.getTimestamp("logged_at").toString() : null);
                    m.put("notes", rs.getString("notes"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> logDose(int scheduleId, int patientId, int userId, LocalDate date,
                                       String newStatus, String notes) throws SQLException {
        String verifySql = """
            SELECT s.medicine_id, m.medicine_name, m.stock_quantity, m.refill_threshold,
                   l.status AS prev_status
            FROM medicine_schedules s
            JOIN medicines m ON s.medicine_id = m.medicine_id
            LEFT JOIN medicine_logs l ON s.schedule_id = l.schedule_id AND l.log_date = ?
            WHERE s.schedule_id = ? AND s.patient_id = ?
            LIMIT 1
            """;

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int medicineId;
                String medName;
                int stock;
                int threshold;
                String prevStatus;

                try (PreparedStatement ps = conn.prepareStatement(verifySql)) {
                    ps.setDate(1, java.sql.Date.valueOf(date));
                    ps.setInt(2, scheduleId);
                    ps.setInt(3, patientId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Medicine schedule not found for this patient");
                        }
                        medicineId = rs.getInt("medicine_id");
                        medName = rs.getString("medicine_name");
                        stock = rs.getInt("stock_quantity");
                        threshold = rs.getInt("refill_threshold");
                        prevStatus = rs.getString("prev_status");
                    }
                }

                String upsertLog = """
                    INSERT INTO medicine_logs (schedule_id, patient_id, log_date, status, logged_at, notes)
                    VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, ?)
                    ON DUPLICATE KEY UPDATE
                        status = VALUES(status),
                        logged_at = CURRENT_TIMESTAMP,
                        notes = VALUES(notes)
                    """;
                try (PreparedStatement ps = conn.prepareStatement(upsertLog)) {
                    ps.setInt(1, scheduleId);
                    ps.setInt(2, patientId);
                    ps.setDate(3, java.sql.Date.valueOf(date));
                    ps.setString(4, newStatus);
                    ps.setString(5, notes);
                    ps.executeUpdate();
                }

                boolean lowStockTriggered = false;
                if ("TAKEN".equals(newStatus) && !"TAKEN".equals(prevStatus) && stock > 0) {
                    int nextStock = stock - 1;
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE medicines SET stock_quantity = ? WHERE medicine_id = ?")) {
                        ps.setInt(1, nextStock);
                        ps.setInt(2, medicineId);
                        ps.executeUpdate();
                    }
                    stock = nextStock;
                    if (nextStock <= threshold) {
                        lowStockTriggered = true;
                    }
                }

                conn.commit();

                NotificationDAO notifDAO = new NotificationDAO();
                if (lowStockTriggered) {
                    notifDAO.create(userId, "MEDICINE_REMINDER",
                            "Low Stock Alert: " + medName,
                            medName + " has only " + stock + " unit(s) remaining. Time to refill.",
                            "meditrack");
                }
                if ("MISSED".equals(newStatus)) {
                    notifDAO.create(userId, "MISSED_MEDICINE",
                            "Missed Dose Recorded: " + medName,
                            "You marked " + medName + " on " + date + " as Missed. Stay consistent with your schedule.",
                            "meditrack");
                }

                Map<String, Object> result = new LinkedHashMap<>();
                result.put("scheduleId", scheduleId);
                result.put("status", newStatus);
                result.put("stockQuantity", stock);
                result.put("lowStock", stock <= threshold);
                return result;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                if (e instanceof IllegalArgumentException iae) throw iae;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public boolean restockMedicine(int medicineId, int patientId, int addUnits) throws SQLException {
        String sql = "UPDATE medicines SET stock_quantity = stock_quantity + ? WHERE medicine_id = ? AND patient_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, addUnits);
            ps.setInt(2, medicineId);
            ps.setInt(3, patientId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean deleteMedicine(int medicineId, int patientId) throws SQLException {
        String sql = "DELETE FROM medicines WHERE medicine_id = ? AND patient_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, medicineId);
            ps.setInt(2, patientId);
            return ps.executeUpdate() > 0;
        }
    }

    public List<Map<String, Object>> getHistory(int patientId, int limit) throws SQLException {
        String sql = """
            SELECT l.log_id, l.log_date, l.status, l.logged_at, l.notes,
                   TIME_FORMAT(s.scheduled_time, '%H:%i') AS scheduled_time, s.time_label,
                   m.medicine_name, m.dosage, m.form_type
            FROM medicine_logs l
            JOIN medicine_schedules s ON l.schedule_id = s.schedule_id
            JOIN medicines m ON s.medicine_id = m.medicine_id
            WHERE l.patient_id = ?
            ORDER BY l.log_date DESC, s.scheduled_time DESC
            LIMIT ?
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("logId", rs.getInt("log_id"));
                    m.put("logDate", rs.getDate("log_date").toString());
                    m.put("status", rs.getString("status"));
                    m.put("loggedAt", rs.getTimestamp("logged_at") != null ? rs.getTimestamp("logged_at").toString() : null);
                    m.put("notes", rs.getString("notes"));
                    m.put("scheduledTime", rs.getString("scheduled_time"));
                    m.put("timeLabel", rs.getString("time_label"));
                    m.put("medicineName", rs.getString("medicine_name"));
                    m.put("dosage", rs.getString("dosage"));
                    m.put("formType", rs.getString("form_type"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> getAdherenceReport(int patientId, int days) throws SQLException {
        String summarySql = """
            SELECT
                SUM(CASE WHEN status = 'TAKEN' THEN 1 ELSE 0 END) AS taken_cnt,
                SUM(CASE WHEN status = 'MISSED' THEN 1 ELSE 0 END) AS missed_cnt,
                SUM(CASE WHEN status = 'SKIPPED' THEN 1 ELSE 0 END) AS skipped_cnt
            FROM medicine_logs
            WHERE patient_id = ?
              AND log_date >= DATE_SUB(CURDATE(), INTERVAL ? DAY)
            """;
        String dailySql = """
            SELECT log_date,
                   SUM(CASE WHEN status = 'TAKEN' THEN 1 ELSE 0 END) AS taken_cnt,
                   SUM(CASE WHEN status = 'MISSED' THEN 1 ELSE 0 END) AS missed_cnt
            FROM medicine_logs
            WHERE patient_id = ?
              AND log_date >= DATE_SUB(CURDATE(), INTERVAL ? DAY)
            GROUP BY log_date
            ORDER BY log_date ASC
            """;

        Map<String, Object> report = new LinkedHashMap<>();
        int taken = 0, missed = 0, skipped = 0;

        try (Connection conn = DBConfig.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(summarySql)) {
                ps.setInt(1, patientId);
                ps.setInt(2, days);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        taken = rs.getInt("taken_cnt");
                        missed = rs.getInt("missed_cnt");
                        skipped = rs.getInt("skipped_cnt");
                    }
                }
            }

            List<Map<String, Object>> daily = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(dailySql)) {
                ps.setInt(1, patientId);
                ps.setInt(2, days);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> d = new LinkedHashMap<>();
                        d.put("date", rs.getDate("log_date").toString());
                        d.put("taken", rs.getInt("taken_cnt"));
                        d.put("missed", rs.getInt("missed_cnt"));
                        daily.add(d);
                    }
                }
            }

            int totalDecided = taken + missed;
            int adherencePct = totalDecided == 0 ? 100 : (int) Math.round((taken * 100.0) / totalDecided);

            report.put("days", days);
            report.put("takenCount", taken);
            report.put("missedCount", missed);
            report.put("skippedCount", skipped);
            report.put("adherencePercentage", adherencePct);
            report.put("dailyBreakdown", daily);
        }
        return report;
    }

    private List<Map<String, Object>> parseScheduleSummary(String raw) {
        List<Map<String, Object>> schedules = new ArrayList<>();
        if (raw == null || raw.isBlank()) return schedules;
        for (String item : raw.split(";")) {
            String[] parts = item.split("\\|");
            if (parts.length == 5) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("scheduleId", Integer.parseInt(parts[0]));
                s.put("scheduledTime", parts[1]);
                s.put("timeLabel", parts[2]);
                s.put("startDate", parts[3]);
                s.put("endDate", parts[4]);
                schedules.add(s);
            }
        }
        return schedules;
    }

    private String inferTimeLabel(LocalTime time) {
        int hour = time.getHour();
        if (hour < 12) return "Morning";
        if (hour < 17) return "Afternoon";
        if (hour < 21) return "Evening";
        return "Night";
    }
}
