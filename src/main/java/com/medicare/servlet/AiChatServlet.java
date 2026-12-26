package com.medicare.servlet;

import com.medicare.dao.AiChatbotDAO;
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
 * Servlet for Feature One (v6): AI Medical Assistant Chatbot (/api/chatbot/*).
 */
public class AiChatServlet extends HttpServlet {
    private final AiChatbotDAO chatDAO = new AiChatbotDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (!"/history".equals(path) && !"".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown chatbot endpoint.");
            return;
        }
        try {
            JsonUtil.sendSuccess(resp, "Chatbot session loaded", chatDAO.getSessionAndHistory(userId));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to load AI chat history.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        Integer doctorId = (Integer) session.getAttribute("doctorId");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (!"/message".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown chatbot POST endpoint.");
            return;
        }
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String msg = body.get("message") != null ? body.get("message").toString() : "";
        String lang = ValidationUtil.str(body, "languageCode");
        try {
            Map<String, Object> out = chatDAO.handleMessage(userId, role, patientId, doctorId, donorId, msg, lang);
            JsonUtil.sendSuccess(resp, "Assistant reply ready", out);
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            int code = ise.getMessage() != null && ise.getMessage().contains("rate limit") ? 429 : HttpServletResponse.SC_CONFLICT;
            JsonUtil.sendError(resp, code, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "AI assistant encountered a temporary error.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (!"/consent".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown chatbot PUT endpoint.");
            return;
        }
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        boolean consent = ValidationUtil.boolVal(body, "aiConsentAccepted", false);
        String lang = ValidationUtil.str(body, "languageCode");
        try {
            chatDAO.updateConsentAndLanguage(userId, consent, lang);
            JsonUtil.sendSuccess(resp, "AI chatbot preferences saved.", Map.of("aiConsentAccepted", consent));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to save AI consent preference.");
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (!"/history".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown chatbot DELETE endpoint.");
            return;
        }
        try {
            chatDAO.clearHistory(userId);
            JsonUtil.sendSuccess(resp, "Conversation history cleared.", Map.of("cleared", true));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to clear chat history.");
        }
    }
}
