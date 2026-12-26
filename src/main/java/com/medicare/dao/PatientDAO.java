package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.util.*;

/**
 * JDBC DAO for Patient profiles, completion metrics, and admin listings.
 */
public class PatientDAO {

    public Map<String, Object> findByUserId(int userId) throws SQLException {
        String sql = """
            SELECT p.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active,
                   pi.medicare_id, pi.verification_status AS identity_status
            FROM patients p
            JOIN users u ON p.user_id = u.user_id
            LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id
            WHERE p.user_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapPatient(rs) : null;
            }
        }
    }

    public Map<String, Object> findByPatientId(int patientId) throws SQLException {
        String sql = """
            SELECT p.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active,
                   pi.medicare_id, pi.verification_status AS identity_status
            FROM patients p
            JOIN users u ON p.user_id = u.user_id
            LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id
            WHERE p.patient_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapPatient(rs) : null;
            }
        }
    }

    public boolean updateProfile(int patientId, String dob, String gender, String bloodGroup,
                                 String allergies, String chronicConditions,
                                 String emergencyName, String emergencyPhone,
                                 String address, String city, Double heightCm, Double weightKg) throws SQLException {
        String sql = """
            UPDATE patients
            SET date_of_birth = ?, gender = ?, blood_group = ?, allergies = ?,
                chronic_conditions = ?, emergency_contact_name = ?, emergency_contact_phone = ?,
                address = ?, city = ?, height_cm = ?, weight_kg = ?
            WHERE patient_id = ?
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            if (dob != null && !dob.isBlank()) ps.setDate(1, java.sql.Date.valueOf(dob));
            else ps.setNull(1, Types.DATE);
            ps.setString(2, gender != null && !gender.isBlank() ? gender : "Prefer not to say");
            if (bloodGroup != null && !bloodGroup.isBlank()) ps.setString(3, bloodGroup);
            else ps.setNull(3, Types.VARCHAR);
            ps.setString(4, allergies);
            ps.setString(5, chronicConditions);
            ps.setString(6, emergencyName);
            ps.setString(7, emergencyPhone);
            ps.setString(8, address);
            ps.setString(9, city);
            if (heightCm != null) ps.setDouble(10, heightCm); else ps.setNull(10, Types.DECIMAL);
            if (weightKg != null) ps.setDouble(11, weightKg); else ps.setNull(11, Types.DECIMAL);
            ps.setInt(12, patientId);
            return ps.executeUpdate() > 0;
        }
    }

    public List<Map<String, Object>> listAllPatients() throws SQLException {
        String sql = """
            SELECT p.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active,
                   pi.medicare_id, pi.verification_status AS identity_status
            FROM patients p
            JOIN users u ON p.user_id = u.user_id
            LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id
            ORDER BY u.full_name ASC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapPatient(rs));
            }
        }
        return list;
    }

    private Map<String, Object> mapPatient(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        int patientId = rs.getInt("patient_id");
        m.put("patientId", patientId);
        String mcId = rs.getString("medicare_id");
        m.put("medicareId", mcId != null ? mcId : String.format("MC-PAT-%04d", patientId));
        m.put("healthCardNumber", mcId != null ? mcId : String.format("MC-PAT-%04d", patientId));
        m.put("identityVerificationStatus", rs.getString("identity_status") != null ? rs.getString("identity_status") : "PENDING");
        m.put("userId", rs.getInt("user_id"));
        m.put("username", rs.getString("username"));
        m.put("email", rs.getString("email"));
        m.put("fullName", rs.getString("full_name"));
        m.put("phone", rs.getString("phone"));
        m.put("avatarColor", rs.getString("avatar_color"));
        m.put("isActive", rs.getBoolean("is_active"));
        m.put("dateOfBirth", rs.getDate("date_of_birth") != null ? rs.getDate("date_of_birth").toString() : null);
        m.put("gender", rs.getString("gender"));
        m.put("bloodGroup", rs.getString("blood_group"));
        m.put("allergies", rs.getString("allergies"));
        m.put("chronicConditions", rs.getString("chronic_conditions"));
        m.put("emergencyContactName", rs.getString("emergency_contact_name"));
        m.put("emergencyContactPhone", rs.getString("emergency_contact_phone"));
        m.put("address", rs.getString("address"));
        m.put("city", rs.getString("city"));
        BigDecimalObj(m, rs, "height_cm", "heightCm");
        BigDecimalObj(m, rs, "weight_kg", "weightKg");
        m.put("profileCompletion", calculateCompletion(m));
        return m;
    }

    private void BigDecimalObj(Map<String, Object> m, ResultSet rs, String col, String key) throws SQLException {
        double v = rs.getDouble(col);
        m.put(key, rs.wasNull() ? null : v);
    }

    private int calculateCompletion(Map<String, Object> m) {
        String[] fields = {
            "fullName", "phone", "email", "dateOfBirth", "gender",
            "bloodGroup", "allergies", "chronicConditions",
            "emergencyContactName", "emergencyContactPhone", "address", "city"
        };
        int filled = 0;
        for (String f : fields) {
            Object v = m.get(f);
            if (v != null && !v.toString().isBlank()) filled++;
        }
        if (m.get("heightCm") != null) filled++;
        if (m.get("weightKg") != null) filled++;
        return (int) Math.round((filled * 100.0) / (fields.length + 2));
    }
}
