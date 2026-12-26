package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/**
 * JDBC DAO for HealthCard: Digital records, document storage metadata, timeline, and doctor access authorizations.
 */
public class MedicalRecordDAO {

    public List<Map<String, Object>> listForPatient(int patientId) throws SQLException {
        String sql = """
            SELECT mr.*, u.full_name AS uploaded_by_name
            FROM medical_records mr
            JOIN users u ON mr.uploaded_by_user_id = u.user_id
            WHERE mr.patient_id = ?
            ORDER BY mr.record_date DESC, mr.created_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRecord(rs));
                }
            }
        }
        return list;
    }

    public int createRecord(int patientId, int uploadedByUserId, String title, String category,
                            LocalDate recordDate, String hospitalOrLab, String notes,
                            String fileName, String storedFileName, String fileType, long fileSize) throws SQLException {
        String sql = """
            INSERT INTO medical_records
                (patient_id, uploaded_by_user_id, title, category, record_date, hospital_or_lab,
                 notes, file_name, stored_file_name, file_type, file_size_bytes)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        int recordId;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, patientId);
            ps.setInt(2, uploadedByUserId);
            ps.setString(3, title);
            ps.setString(4, category);
            ps.setDate(5, java.sql.Date.valueOf(recordDate));
            ps.setString(6, hospitalOrLab);
            ps.setString(7, notes);
            ps.setString(8, fileName);
            ps.setString(9, storedFileName);
            ps.setString(10, fileType);
            ps.setLong(11, fileSize);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("Failed to insert medical record");
                recordId = keys.getInt(1);
            }
        }

        // Notify patient of report upload confirmation
        String patUserSql = "SELECT user_id FROM patients WHERE patient_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(patUserSql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    new NotificationDAO().create(rs.getInt("user_id"), "RECORD_UPLOADED",
                            "Medical Report Uploaded: " + title,
                            "File '" + fileName + "' (" + category + ") has been stored in your HealthCard.",
                            "healthcard");
                }
            }
        }
        return recordId;
    }

    public Map<String, Object> findById(int recordId) throws SQLException {
        String sql = """
            SELECT mr.*, u.full_name AS uploaded_by_name
            FROM medical_records mr
            JOIN users u ON mr.uploaded_by_user_id = u.user_id
            WHERE mr.record_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRecord(rs) : null;
            }
        }
    }

    public String deleteRecord(int recordId, int patientId) throws SQLException {
        String findSql = "SELECT stored_file_name FROM medical_records WHERE record_id = ? AND patient_id = ?";
        String stored = null;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(findSql)) {
            ps.setInt(1, recordId);
            ps.setInt(2, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                stored = rs.getString("stored_file_name");
            }
        }
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM medical_records WHERE record_id = ? AND patient_id = ?")) {
            ps.setInt(1, recordId);
            ps.setInt(2, patientId);
            ps.executeUpdate();
        }
        return stored;
    }

    public boolean isDoctorAuthorized(int patientId, int doctorId) throws SQLException {
        String sql = "SELECT is_authorized FROM record_authorizations WHERE patient_id = ? AND doctor_id = ? LIMIT 1";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setInt(2, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean("is_authorized");
            }
        }
    }

    public void setDoctorAuthorization(int patientId, int doctorId, boolean authorized) throws SQLException {
        String sql = """
            INSERT INTO record_authorizations (patient_id, doctor_id, is_authorized)
            VALUES (?, ?, ?)
            ON DUPLICATE KEY UPDATE is_authorized = VALUES(is_authorized), granted_at = CURRENT_TIMESTAMP
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setInt(2, doctorId);
            ps.setBoolean(3, authorized);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listAuthorizationsForPatient(int patientId) throws SQLException {
        String sql = """
            SELECT d.doctor_id, u.full_name AS doctor_name, d.specialization, d.department,
                   COALESCE(ra.is_authorized, FALSE) AS is_authorized, ra.granted_at
            FROM doctors d
            JOIN users u ON d.user_id = u.user_id
            LEFT JOIN record_authorizations ra ON d.doctor_id = ra.doctor_id AND ra.patient_id = ?
            WHERE u.is_active = TRUE
            ORDER BY u.full_name ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("doctorId", rs.getInt("doctor_id"));
                    m.put("doctorName", rs.getString("doctor_name"));
                    m.put("specialization", rs.getString("specialization"));
                    m.put("department", rs.getString("department"));
                    m.put("isAuthorized", rs.getBoolean("is_authorized"));
                    m.put("grantedAt", rs.getTimestamp("granted_at") != null ? rs.getTimestamp("granted_at").toString() : null);
                    list.add(m);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> listAuthorizedPatientsForDoctor(int doctorId) throws SQLException {
        String sql = """
            SELECT p.patient_id, u.full_name, u.phone, u.email, p.blood_group, p.gender, p.date_of_birth,
                   p.allergies, p.chronic_conditions, ra.granted_at
            FROM record_authorizations ra
            JOIN patients p ON ra.patient_id = p.patient_id
            JOIN users u ON p.user_id = u.user_id
            WHERE ra.doctor_id = ? AND ra.is_authorized = TRUE
            ORDER BY u.full_name ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, doctorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    int pid = rs.getInt("patient_id");
                    m.put("patientId", pid);
                    m.put("healthCardNumber", String.format("MC-PAT-%04d", pid));
                    m.put("fullName", rs.getString("full_name"));
                    m.put("phone", rs.getString("phone"));
                    m.put("email", rs.getString("email"));
                    m.put("bloodGroup", rs.getString("blood_group"));
                    m.put("gender", rs.getString("gender"));
                    m.put("dateOfBirth", rs.getDate("date_of_birth") != null ? rs.getDate("date_of_birth").toString() : null);
                    m.put("allergies", rs.getString("allergies"));
                    m.put("chronicConditions", rs.getString("chronic_conditions"));
                    m.put("grantedAt", rs.getTimestamp("granted_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> getMedicalTimeline(int patientId) throws SQLException {
        String sql = """
            SELECT 'RECORD' AS event_type, mr.record_date AS event_date, mr.title AS event_title,
                   CONCAT(mr.category, ' • ', COALESCE(mr.hospital_or_lab, 'Clinic')) AS event_subtitle,
                   mr.notes AS event_details
            FROM medical_records mr
            WHERE mr.patient_id = ?
            UNION ALL
            SELECT 'APPOINTMENT' AS event_type, a.appointment_date AS event_date,
                   CONCAT('Consultation: ', du.full_name, ' (', d.specialization, ')') AS event_title,
                   CONCAT('Status: ', a.status, ' • Slot ', a.time_slot) AS event_subtitle,
                   COALESCE(a.doctor_notes, a.reason) AS event_details
            FROM appointments a
            JOIN doctors d ON a.doctor_id = d.doctor_id
            JOIN users du ON d.user_id = du.user_id
            WHERE a.patient_id = ?
            UNION ALL
            SELECT 'MEDICINE' AS event_type, ms.start_date AS event_date,
                   CONCAT('Medication Started: ', m.medicine_name, ' ', m.dosage) AS event_title,
                   CONCAT(m.frequency, ' • Until ', ms.end_date) AS event_subtitle,
                   m.instructions AS event_details
            FROM medicine_schedules ms
            JOIN medicines m ON ms.medicine_id = m.medicine_id
            WHERE ms.patient_id = ?
            GROUP BY m.medicine_id, ms.start_date, ms.end_date, m.medicine_name, m.dosage, m.frequency, m.instructions
            ORDER BY event_date DESC
            LIMIT 40
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            ps.setInt(2, patientId);
            ps.setInt(3, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("eventType", rs.getString("event_type"));
                    m.put("eventDate", rs.getDate("event_date").toString());
                    m.put("title", rs.getString("event_title"));
                    m.put("subtitle", rs.getString("event_subtitle"));
                    m.put("details", rs.getString("event_details"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    private Map<String, Object> mapRecord(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recordId", rs.getInt("record_id"));
        m.put("patientId", rs.getInt("patient_id"));
        m.put("uploadedByUserId", rs.getInt("uploaded_by_user_id"));
        m.put("uploadedByName", rs.getString("uploaded_by_name"));
        m.put("title", rs.getString("title"));
        m.put("category", rs.getString("category"));
        m.put("recordDate", rs.getDate("record_date").toString());
        m.put("hospitalOrLab", rs.getString("hospital_or_lab"));
        m.put("notes", rs.getString("notes"));
        m.put("fileName", rs.getString("file_name"));
        m.put("storedFileName", rs.getString("stored_file_name"));
        m.put("fileType", rs.getString("file_type"));
        m.put("fileSizeBytes", rs.getLong("file_size_bytes"));
        m.put("createdAt", rs.getTimestamp("created_at").toString());
        return m;
    }
}
