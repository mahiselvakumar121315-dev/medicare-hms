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
 * Servlet handling Voice Healthcare Assistant commands (/api/voice/command)
 * and EmergencyConnect directory (/api/voice/emergency) + Admin Voice governance (/api/voice/admin).
 */
public class VoiceCommandServlet extends HttpServlet {
    private final VoiceAssistantDAO voiceDAO = new VoiceAssistantDAO();

    private String resolveRoute(HttpServletRequest req) {
        String pi = req.getPathInfo();
        if (pi != null && !pi.isEmpty()) return pi;
        String sp = req.getServletPath();
        if (sp != null && sp.startsWith("/api/voice/")) {
            return sp.substring("/api/voice".length());
        }
        return "";
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        String path = resolveRoute(req);

        try {
            if ("/emergency".equals(path)) {
                JsonUtil.sendSuccess(resp, "EmergencyConnect directory loaded",
                        voiceDAO.getEmergencyDirectory("PATIENT".equals(role) ? patientId : null));
            } else if ("/admin".equals(path)) {
                if (!"ADMIN".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Administrator access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Voice administration overview loaded", voiceDAO.getAdminVoiceOverview());
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown voice endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Voice service database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer patientId = (Integer) session.getAttribute("patientId");
        Integer doctorId = (Integer) session.getAttribute("doctorId");
        String path = resolveRoute(req);
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if ("/command".equals(path)) {
                String utterance = ValidationUtil.str(body, "utterance");
                String lang = ValidationUtil.str(body, "languageCode");
                boolean isSpeech = ValidationUtil.boolVal(body, "isSpeech", false);
                Map<String, Object> res = voiceDAO.processCommand(userId, role, patientId, doctorId, utterance, lang, isSpeech);
                JsonUtil.sendSuccess(resp, "Voice command processed", res);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown voice command route.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            int code = ise.getMessage() != null && ise.getMessage().startsWith("Voice command rate") ? 429 : HttpServletResponse.SC_CONFLICT;
            JsonUtil.sendError(resp, code, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Voice command failed safely.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        String path = resolveRoute(req);
        if (!"/admin".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown voice PUT endpoint.");
            return;
        }
        if (!"ADMIN".equals(role)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Administrator access required.");
            return;
        }
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        boolean enabled = ValidationUtil.boolVal(body, "voiceEnabled", true);
        String allowedCsv = ValidationUtil.str(body, "allowedIntents");
        try {
            JsonUtil.sendSuccess(resp, "Voice assistant governance settings updated.",
                    voiceDAO.updateAdminVoiceConfig(enabled, allowedCsv, userId));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update voice configuration.");
        }
    }
}
