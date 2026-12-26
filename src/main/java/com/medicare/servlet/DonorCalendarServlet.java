package com.medicare.servlet;

import com.medicare.dao.DonorCalendarDAO;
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
 * Unified Servlet for Blood Donor Availability Calendar (/api/donors/*)
 * and Privacy-Preserving Blood Matching & Consent Workflows (/api/blood/*).
 */
public class DonorCalendarServlet extends HttpServlet {
    private final DonorCalendarDAO calendarDAO = new DonorCalendarDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String servletPath = req.getServletPath();
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if ("/api/donors".equals(servletPath)) {
                if ("/availability".equals(path)) {
                    Integer targetDonorId = donorId;
                    String qId = req.getParameter("donorId");
                    if (qId != null && !qId.isBlank()) {
                        int reqDonor = Integer.parseInt(qId);
                        if (!"ADMIN".equals(role) && (donorId == null || donorId != reqDonor)) {
                            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "You may only inspect your own donor availability calendar.");
                            return;
                        }
                        targetDonorId = reqDonor;
                    }
                    if (targetDonorId == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Registered Donor profile required.");
                        return;
                    }
                    JsonUtil.sendSuccess(resp, "Donor availability calendar loaded", calendarDAO.getDonorCalendarAndPrefs(targetDonorId));
                } else {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown donor endpoint.");
                }
            } else {
                // /api/blood/*
                if ("/eligible-matches".equals(path)) {
                    String bg = req.getParameter("bloodGroup");
                    String city = req.getParameter("city");
                    LocalDate dt = ValidationUtil.parseDate(req.getParameter("neededDate"));
                    JsonUtil.sendSuccess(resp, "Privacy-protected donor matches loaded",
                            calendarDAO.findEligibleMatches(bg, city, dt, userId, role));
                } else {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown blood endpoint.");
                }
            }
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Donor calendar database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handleWrite(req, resp, false);
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handleWrite(req, resp, true);
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        if (!"DONOR".equals(role) || donorId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only verified Blood Donors can modify their availability calendar.");
            return;
        }
        if (!path.matches("^/availability/\\d+$")) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown delete availability path.");
            return;
        }
        int availId = Integer.parseInt(path.split("/")[2]);
        try {
            boolean ok = calendarDAO.deleteAvailabilitySlot(donorId, availId);
            if (!ok) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Availability entry not found or does not belong to you.");
                return;
            }
            JsonUtil.sendSuccess(resp, "Availability slot removed.", null);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to delete availability slot.");
        }
    }

    private void handleWrite(HttpServletRequest req, HttpServletResponse resp, boolean isPut) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String fullName = (String) session.getAttribute("fullName");
        String servletPath = req.getServletPath();
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if ("/api/donors".equals(servletPath)) {
                if (!"DONOR".equals(role) || donorId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only the owning Blood Donor can manage their calendar & privacy.");
                    return;
                }
                if ("/availability".equals(path)) {
                    LocalDate dt = ValidationUtil.parseDate(ValidationUtil.str(body, "availableDate"));
                    String stTime = ValidationUtil.str(body, "startTime");
                    String enTime = ValidationUtil.str(body, "endTime");
                    String status = ValidationUtil.str(body, "status");
                    String note = ValidationUtil.str(body, "note");
                    Map<String, Object> saved = calendarDAO.saveAvailabilitySlot(donorId, dt, stTime, enTime, status, note);
                    if (isPut) JsonUtil.sendSuccess(resp, "Donor availability updated.", saved);
                    else JsonUtil.sendCreated(resp, "Donor availability slot saved.", saved);
                } else if ("/preferences".equals(path)) {
                    boolean reqNotif = ValidationUtil.boolVal(body, "requestNotificationsEnabled", true);
                    boolean expRem = ValidationUtil.boolVal(body, "expiryReminderEnabled", true);
                    String area = ValidationUtil.str(body, "preferredRequestArea");
                    Integer maxReqs = ValidationUtil.intVal(body, "maxRequestsPerPeriod");
                    Integer pDays = ValidationUtil.intVal(body, "periodDays");
                    String gStatus = ValidationUtil.str(body, "availabilityStatus");
                    Boolean withdrawConsent = body.containsKey("withdrawConsent") ? ValidationUtil.boolVal(body, "withdrawConsent", false) : null;
                    calendarDAO.updatePreferences(donorId, reqNotif, expRem, area,
                            maxReqs != null ? maxReqs : 3, pDays != null ? pDays : 7, gStatus, withdrawConsent);
                    JsonUtil.sendSuccess(resp, "Donor notification & privacy preferences saved.", calendarDAO.getDonorCalendarAndPrefs(donorId));
                } else {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown donor endpoint.");
                }
            } else {
                // /api/blood/*
                if ("/request-response".equals(path)) {
                    if (!"DONOR".equals(role) || donorId == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only verified Blood Donors can accept or decline blood requests.");
                        return;
                    }
                    Integer reqId = ValidationUtil.intVal(body, "requestId");
                    String decision = ValidationUtil.str(body, "decision");
                    boolean consent = ValidationUtil.boolVal(body, "consentContact", false);
                    String msg = ValidationUtil.str(body, "message");
                    if (reqId == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "requestId is required.");
                        return;
                    }
                    Map<String, Object> res = calendarDAO.respondToRequest(reqId, donorId, fullName, decision, consent, msg);
                    JsonUtil.sendSuccess(resp, "Donor response recorded (" + res.get("responseStatus") + ").", res);
                } else if (path.matches("^/requests/\\d+/lifecycle$")) {
                    int reqId = Integer.parseInt(path.split("/")[2]);
                    String nextStatus = ValidationUtil.str(body, "status");
                    if (ValidationUtil.isBlank(nextStatus)) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "status is required.");
                        return;
                    }
                    calendarDAO.updateRequestLifecycle(reqId, userId, role, nextStatus);
                    JsonUtil.sendSuccess(resp, "Blood request marked " + nextStatus.toUpperCase() + ".", null);
                } else if ("/report".equals(path)) {
                    Integer tDonor = ValidationUtil.intVal(body, "targetDonorId");
                    Integer tReq = ValidationUtil.intVal(body, "targetRequestId");
                    String reason = ValidationUtil.str(body, "reason");
                    int id = calendarDAO.reportAbuse(userId, tDonor, tReq, reason);
                    JsonUtil.sendCreated(resp, "Abuse/fraud report submitted for Admin moderation (#" + id + ").", Map.of("reportId", id));
                } else {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown blood endpoint.");
                }
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Blood donor service error.");
        }
    }
}
