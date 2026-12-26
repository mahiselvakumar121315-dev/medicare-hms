package com.medicare.servlet;

import com.medicare.dao.DashboardDAO;
import com.medicare.util.JsonUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

/**
 * Serves live role-based dashboard statistics and chart datasets from MySQL.
 */
public class DashboardServlet extends HttpServlet {
    private final DashboardDAO dashboardDAO = new DashboardDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");

        try {
            Map<String, Object> data;
            switch (role) {
                case "ADMIN" -> data = dashboardDAO.getAdminOverview();
                case "PATIENT" -> {
                    Integer patientId = (Integer) session.getAttribute("patientId");
                    if (patientId == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Patient profile missing.");
                        return;
                    }
                    data = dashboardDAO.getPatientOverview(patientId, userId);
                }
                case "DOCTOR" -> {
                    Integer doctorId = (Integer) session.getAttribute("doctorId");
                    if (doctorId == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Doctor profile missing.");
                        return;
                    }
                    data = dashboardDAO.getDoctorOverview(doctorId, userId);
                }
                case "DONOR" -> {
                    Integer donorId = (Integer) session.getAttribute("donorId");
                    if (donorId == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Donor profile missing.");
                        return;
                    }
                    data = dashboardDAO.getDonorOverview(donorId, userId);
                }
                default -> {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Unsupported role.");
                    return;
                }
            }
            JsonUtil.sendSuccess(resp, "Dashboard loaded", data);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to load dashboard data.");
        }
    }
}
