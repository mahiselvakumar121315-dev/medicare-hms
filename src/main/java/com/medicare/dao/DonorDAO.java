package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.util.*;

/**
 * JDBC DAO for Blood Donor profiles with consent-aware privacy protection.
 */
public class DonorDAO {

    public Map<String, Object> findByUserId(int userId) throws SQLException {
        String sql = """
            SELECT d.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active
            FROM donors d
            JOIN users u ON d.user_id = u.user_id
            WHERE d.user_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapDonor(rs, true) : null;
            }
        }
    }

    public List<Map<String, Object>> searchDonors(String bloodGroup, String city, boolean availableOnly, boolean isAdmin) throws SQLException {
        StringBuilder sb = new StringBuilder("""
            SELECT d.*, u.username, u.email, u.full_name, u.phone, u.avatar_color, u.is_active
            FROM donors d
            JOIN users u ON d.user_id = u.user_id
            WHERE u.is_active = TRUE
            """);
        List<Object> params = new ArrayList<>();
        if (bloodGroup != null && !bloodGroup.isBlank() && !"ALL".equalsIgnoreCase(bloodGroup)) {
            sb.append(" AND d.blood_group = ? ");
            params.add(bloodGroup.trim().toUpperCase());
        }
        if (city != null && !city.isBlank()) {
            sb.append(" AND d.city LIKE ? ");
            params.add("%" + city.trim() + "%");
        }
        if (availableOnly) {
            sb.append(" AND d.availability_status = 'AVAILABLE' ");
        }
        sb.append(" ORDER BY (d.availability_status = 'AVAILABLE') DESC, d.total_donations DESC, u.full_name ASC ");

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sb.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    boolean consent = rs.getBoolean("consent_contact_sharing");
                    list.add(mapDonor(rs, isAdmin || consent));
                }
            }
        }
        return list;
    }

    public boolean updateDonorProfile(int donorId, String bloodGroup, String city, String state,
                                      String address, String availabilityStatus, boolean consentSharing,
                                      Integer age, Double weightKg, String notes) throws SQLException {
        String sql = """
            UPDATE donors
            SET blood_group = ?, city = ?, state = ?, address = ?,
                availability_status = ?, consent_contact_sharing = ?,
                age = ?, weight_kg = ?, medical_eligibility_notes = ?
            WHERE donor_id = ?
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bloodGroup);
            ps.setString(2, city);
            ps.setString(3, state);
            ps.setString(4, address);
            ps.setString(5, availabilityStatus);
            ps.setBoolean(6, consentSharing);
            if (age != null) ps.setInt(7, age); else ps.setNull(7, Types.INTEGER);
            if (weightKg != null) ps.setDouble(8, weightKg); else ps.setNull(8, Types.DECIMAL);
            ps.setString(9, notes);
            ps.setInt(10, donorId);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean updateAvailabilityAndConsent(int donorId, String availabilityStatus, boolean consentSharing) throws SQLException {
        String sql = "UPDATE donors SET availability_status = ?, consent_contact_sharing = ? WHERE donor_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, availabilityStatus);
            ps.setBoolean(2, consentSharing);
            ps.setInt(3, donorId);
            return ps.executeUpdate() > 0;
        }
    }

    private Map<String, Object> mapDonor(ResultSet rs, boolean exposeContact) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("donorId", rs.getInt("donor_id"));
        m.put("userId", rs.getInt("user_id"));
        m.put("fullName", rs.getString("full_name"));
        m.put("bloodGroup", rs.getString("blood_group"));
        m.put("city", rs.getString("city"));
        m.put("state", rs.getString("state"));
        m.put("availabilityStatus", rs.getString("availability_status"));
        boolean consent = rs.getBoolean("consent_contact_sharing");
        m.put("consentContactSharing", consent);
        m.put("lastDonationDate", rs.getDate("last_donation_date") != null ? rs.getDate("last_donation_date").toString() : null);
        m.put("totalDonations", rs.getInt("total_donations"));
        m.put("avatarColor", rs.getString("avatar_color"));
        m.put("isActive", rs.getBoolean("is_active"));
        int age = rs.getInt("age");
        m.put("age", rs.wasNull() ? null : age);
        double w = rs.getDouble("weight_kg");
        m.put("weightKg", rs.wasNull() ? null : w);
        m.put("medicalEligibilityNotes", rs.getString("medical_eligibility_notes"));

        if (exposeContact) {
            m.put("phone", rs.getString("phone"));
            m.put("email", rs.getString("email"));
            m.put("address", rs.getString("address"));
            m.put("contactProtected", false);
        } else {
            m.put("phone", "Protected (Requires Donor Consent)");
            m.put("email", "Protected");
            m.put("address", rs.getString("city") + " (Exact address hidden)");
            m.put("contactProtected", true);
        }
        return m;
    }
}
