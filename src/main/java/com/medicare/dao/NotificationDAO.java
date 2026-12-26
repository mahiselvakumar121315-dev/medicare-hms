package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.util.*;

/**
 * JDBC DAO for the integrated MediCare Notification System.
 */
public class NotificationDAO {

    public void create(int userId, String type, String title, String message, String module) throws SQLException {
        String sql = """
            INSERT INTO notifications (user_id, type, title, message, is_read, reference_module)
            VALUES (?, ?, ?, ?, FALSE, ?)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, type);
            ps.setString(3, title);
            ps.setString(4, message);
            ps.setString(5, module);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listForUser(int userId, int limit) throws SQLException {
        String sql = """
            SELECT notification_id, type, title, message, is_read, reference_module, created_at
            FROM notifications
            WHERE user_id = ?
            ORDER BY is_read ASC, created_at DESC
            LIMIT ?
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("notificationId", rs.getInt("notification_id"));
                    m.put("type", rs.getString("type"));
                    m.put("title", rs.getString("title"));
                    m.put("message", rs.getString("message"));
                    m.put("isRead", rs.getBoolean("is_read"));
                    m.put("referenceModule", rs.getString("reference_module"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public int countUnread(int userId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public boolean markRead(int notificationId, int userId) throws SQLException {
        String sql = "UPDATE notifications SET is_read = TRUE WHERE notification_id = ? AND user_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, notificationId);
            ps.setInt(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public int markAllRead(int userId) throws SQLException {
        String sql = "UPDATE notifications SET is_read = TRUE WHERE user_id = ? AND is_read = FALSE";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            return ps.executeUpdate();
        }
    }

    public void notifyCompatibleDonors(String bloodGroup, String city, boolean isEmergency,
                                       String hospitalName, int excludeUserId) throws SQLException {
        String findSql = """
            SELECT d.user_id
            FROM donors d
            WHERE d.blood_group = ?
              AND d.availability_status = 'AVAILABLE'
              AND d.user_id <> ?
            """;
        String type = isEmergency ? "EMERGENCY_BLOOD" : "SYSTEM";
        String title = (isEmergency ? "EMERGENCY: " : "Blood Request: ") + bloodGroup + " Needed in " + city;
        String msg = hospitalName + " (" + city + ") needs " + bloodGroup + " blood. Check BloodLink if you are able to help.";

        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(findSql)) {
            ps.setString(1, bloodGroup);
            ps.setInt(2, excludeUserId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    create(rs.getInt("user_id"), type, title, msg, "bloodlink");
                }
            }
        }
    }
}
