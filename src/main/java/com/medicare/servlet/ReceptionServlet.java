package com.medicare.servlet;

import com.medicare.dao.AppointmentDAO;
import com.medicare.dao.SmartQueueDAO;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/**
 * Receptionist & Front Desk Servlet for QR Smart Check-in & Manual Fallback Check-in.
 * Strictly restricted to RECEPTIONIST or ADMIN roles.
 */
public class ReceptionServlet extends HttpServlet {
    private static final Set<String> ALLOWED_ROLES = Set.of("RECEPTIONIST", "ADMIN");
    private final SmartQueueDAO smartQueueDAO = new SmartQueueDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        if (!ALLOWED_ROLES.contains(role)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Receptionist or Admin authorization required.");
            return;
        }
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        try {
            if ("/queue".equals(path)) {
                String dateStr = req.getParameter("date");
                LocalDate date = (dateStr != null && !dateStr.isBlank())
                        ? ValidationUtil.parseDate(dateStr) : AppointmentDAO.todayIst();
                if (date == null) date = AppointmentDAO.todayIst();
                JsonUtil.sendSuccess(resp, "Front-desk appointment queue loaded", smartQueueDAO.listReceptionQueue(date));
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown reception endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to load reception queue.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        if (!ALLOWED_ROLES.contains(role)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Receptionist or Admin authorization required.");
            return;
        }
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if ("/qr-checkin".equals(path)) {
                String qrPayload = ValidationUtil.str(body, "qrPayload");
                Map<String, Object> res = smartQueueDAO.verifyQrAndCheckIn(qrPayload, userId);
                JsonUtil.sendSuccess(resp, "QR verified & patient checked in (" + res.get("appointmentCode") + ").", res);
            } else if ("/manual-checkin".equals(path)) {
                Integer apptId = ValidationUtil.intVal(body, "appointmentId");
                if (apptId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "appointmentId is required for manual fallback check-in.");
                    return;
                }
                Map<String, Object> res = smartQueueDAO.manualCheckIn(apptId, userId);
                JsonUtil.sendSuccess(resp, "Manual fallback check-in completed (" + res.get("appointmentCode") + ").", res);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown reception endpoint.");
            }
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            int code = ise.getMessage() != null && ise.getMessage().startsWith("Rate limit") ? 429 : HttpServletResponse.SC_CONFLICT;
            JsonUtil.sendError(resp, code, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Check-in database error.");
        }
    }
}
