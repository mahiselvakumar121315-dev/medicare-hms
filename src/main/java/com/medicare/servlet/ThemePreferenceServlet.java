package com.medicare.servlet;

import com.medicare.config.DBConfig;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Set;

/**
 * Global Dark and Light Theme Preference Servlet (/api/preferences/theme).
 * Persists authenticated user choice (LIGHT, DARK, SYSTEM) in user_theme_preferences.
 */
public class ThemePreferenceServlet extends HttpServlet {
    private static final Set<String> ALLOWLIST = Set.of("LIGHT", "DARK", "SYSTEM");

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        if (session == null || session.getAttribute("userId") == null) {
            JsonUtil.sendSuccess(resp, "Default theme preference", Map.of("themeMode", "LIGHT"));
            return;
        }
        int userId = (Integer) session.getAttribute("userId");
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT theme_mode FROM user_theme_preferences WHERE user_id = ? LIMIT 1")) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                String mode = rs.next() ? rs.getString("theme_mode") : "LIGHT";
                JsonUtil.sendSuccess(resp, "Theme preference loaded", Map.of("themeMode", mode));
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to read theme preference.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String raw = ValidationUtil.str(body, "themeMode");
        String mode = raw != null ? raw.trim().toUpperCase() : "";
        if (!ALLOWLIST.contains(mode)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Unsupported theme mode. Choose LIGHT, DARK, or SYSTEM.");
            return;
        }
        String sql = """
            INSERT INTO user_theme_preferences (user_id, theme_mode)
            VALUES (?, ?)
            ON DUPLICATE KEY UPDATE theme_mode = VALUES(theme_mode)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, mode);
            ps.executeUpdate();
            JsonUtil.sendSuccess(resp, "Theme preference saved.", Map.of("themeMode", mode));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to save theme preference.");
        }
    }
}
