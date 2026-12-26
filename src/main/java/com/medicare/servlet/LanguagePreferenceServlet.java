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
import java.util.*;

/**
 * Multi-Language Healthcare Mode Preference & Governance Servlet (/api/preferences/language).
 * Uses a strict allowlist of supported languages: en, ta, hi, te, ml.
 */
public class LanguagePreferenceServlet extends HttpServlet {
    public static final Set<String> SUPPORTED_LANGUAGES = Set.of("en", "ta", "hi", "te", "ml");

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String lang = "en";
        if (session != null && session.getAttribute("userId") != null) {
            int userId = (Integer) session.getAttribute("userId");
            try (Connection conn = DBConfig.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT language_code FROM user_language_preferences WHERE user_id = ?")) {
                ps.setInt(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        String dbLang = rs.getString("language_code");
                        if (SUPPORTED_LANGUAGES.contains(dbLang)) lang = dbLang;
                    }
                }
            } catch (SQLException e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to load language preference.");
                return;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("languageCode", lang);
        out.put("supported", List.of(
                Map.of("code", "en", "label", "English"),
                Map.of("code", "ta", "label", "தமிழ் (Tamil)"),
                Map.of("code", "hi", "label", "हिन्दी (Hindi)"),
                Map.of("code", "te", "label", "తెలుగు (Telugu)"),
                Map.of("code", "ml", "label", "മലയാളം (Malayalam)")
        ));
        JsonUtil.sendSuccess(resp, "Language preference loaded", out);
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        if (session == null || session.getAttribute("userId") == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Authentication required to persist language preference.");
            return;
        }
        int userId = (Integer) session.getAttribute("userId");
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String code = ValidationUtil.str(body, "languageCode");
        if (code == null || !SUPPORTED_LANGUAGES.contains(code.toLowerCase())) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Unsupported language code. Allowed: en, ta, hi, te, ml.");
            return;
        }
        String normalized = code.toLowerCase();
        String sql = """
            INSERT INTO user_language_preferences (user_id, language_code)
            VALUES (?, ?)
            ON DUPLICATE KEY UPDATE language_code = VALUES(language_code)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, normalized);
            ps.executeUpdate();
            session.setAttribute("languageCode", normalized);
            JsonUtil.sendSuccess(resp, "Language preference saved", Map.of("languageCode", normalized));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update language preference.");
        }
    }
}
