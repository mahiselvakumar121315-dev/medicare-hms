package com.medicare.servlet;

import com.medicare.dao.VoiceAssistantDAO;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

/**
 * Manages user consent, privacy mode, and language preference for the Voice Healthcare Assistant (/api/voice/preferences).
 */
public class VoicePreferenceServlet extends HttpServlet {
    private final VoiceAssistantDAO voiceDAO = new VoiceAssistantDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        try {
            JsonUtil.sendSuccess(resp, "Voice preferences loaded", voiceDAO.getUserPreferences(userId));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to load voice preferences.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        boolean consent = ValidationUtil.boolVal(body, "voiceConsentAccepted", false);
        String lang = ValidationUtil.str(body, "preferredLanguage");
        boolean privacy = ValidationUtil.boolVal(body, "privacyMode", true);
        try {
            JsonUtil.sendSuccess(resp, "Voice consent & privacy preferences saved.",
                    voiceDAO.updateUserPreferences(userId, consent, lang, privacy));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to save voice preferences.");
        }
    }
}
