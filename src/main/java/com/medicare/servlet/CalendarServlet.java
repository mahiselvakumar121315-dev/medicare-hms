package com.medicare.servlet;

import com.medicare.config.DBConfig;
import com.medicare.dao.CalendarDAO;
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

/**
 * Smart Interactive Dashboard Calendar Servlet (/api/calendar/events).
 * Aggregates role-scoped healthcare events strictly from the server-side authenticated session.
 */
public class CalendarServlet extends HttpServlet {
    private final CalendarDAO calendarDAO = new CalendarDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        Integer doctorId = (Integer) session.getAttribute("doctorId");
        Integer donorId = (Integer) session.getAttribute("donorId");

        LocalDate today = LocalDate.now(DBConfig.getAppZoneId());
        LocalDate start = today.withDayOfMonth(1);
        LocalDate end = today.withDayOfMonth(today.lengthOfMonth());

        try {
            String startParam = req.getParameter("start");
            String endParam = req.getParameter("end");
            if (!ValidationUtil.isBlank(startParam)) {
                start = ValidationUtil.parseDate(startParam);
            }
            if (!ValidationUtil.isBlank(endParam)) {
                end = ValidationUtil.parseDate(endParam);
            }
            if (start == null || end == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid calendar date parameters (use yyyy-MM-dd).");
                return;
            }
            Map<String, Object> result = calendarDAO.getCalendarEvents(userId, role, patientId, doctorId, donorId, start, end);
            JsonUtil.sendSuccess(resp, "Calendar events loaded", result);
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to load dashboard calendar events.");
        }
    }
}
