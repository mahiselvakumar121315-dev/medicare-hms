package com.medicare.servlet;

import com.medicare.dao.BloodRequestDAO;
import com.medicare.dao.DonorDAO;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

/**
 * Module 3: BloodLink - Smart Blood Donor Network Servlet.
 */
public class BloodLinkServlet extends HttpServlet {
    private final DonorDAO donorDAO = new DonorDAO();
    private final BloodRequestDAO bloodDAO = new BloodRequestDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if ("/donors".equals(path)) {
                String bg = req.getParameter("bloodGroup");
                String city = req.getParameter("city");
                boolean availOnly = "true".equalsIgnoreCase(req.getParameter("availableOnly"));
                JsonUtil.sendSuccess(resp, "Donors loaded",
                        donorDAO.searchDonors(bg, city, availOnly, "ADMIN".equals(role)));
            } else if ("/requests".equals(path)) {
                String bg = req.getParameter("bloodGroup");
                String city = req.getParameter("city");
                boolean emerg = "true".equalsIgnoreCase(req.getParameter("emergencyOnly"));
                String status = req.getParameter("status");
                JsonUtil.sendSuccess(resp, "Blood requests loaded",
                        bloodDAO.listRequests(bg, city, emerg, status, donorId));
            } else if (path.matches("^/requests/\\d+/responses$")) {
                int reqId = Integer.parseInt(path.split("/")[2]);
                JsonUtil.sendSuccess(resp, "Responses loaded",
                        bloodDAO.listResponsesForRequest(reqId, userId, role));
            } else if ("/my-profile".equals(path)) {
                if (!"DONOR".equals(role) || donorId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Donor account required.");
                    return;
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("donor", donorDAO.findByUserId(userId));
                data.put("history", bloodDAO.getDonorContributionHistory(donorId));
                JsonUtil.sendSuccess(resp, "Donor profile loaded", data);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown BloodLink endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "BloodLink database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String fullName = (String) session.getAttribute("fullName");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        Map<String, Object> body = JsonUtil.readJsonBody(req);
        try {
            if ("/requests".equals(path)) {
                String patientName = ValidationUtil.str(body, "patientName");
                String bloodGroup = ValidationUtil.str(body, "bloodGroupNeeded");
                Integer units = ValidationUtil.intVal(body, "unitsNeeded");
                String hospital = ValidationUtil.str(body, "hospitalName");
                String city = ValidationUtil.str(body, "city");
                String phone = ValidationUtil.str(body, "contactPhone");
                String urgency = ValidationUtil.str(body, "urgencyLevel");
                boolean isEmergency = ValidationUtil.boolVal(body, "isEmergency", false);
                LocalDate neededBy = ValidationUtil.parseDate(ValidationUtil.str(body, "neededByDate"));
                String notes = ValidationUtil.str(body, "notes");

                if (ValidationUtil.isBlank(patientName) || ValidationUtil.isBlank(hospital) || ValidationUtil.isBlank(city)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                            "Patient name, hospital name, and city are required.");
                    return;
                }
                if (!ValidationUtil.isValidBloodGroup(bloodGroup)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid blood group must be selected.");
                    return;
                }
                if (!ValidationUtil.isValidPhone(phone)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid contact phone number is required.");
                    return;
                }
                if (units == null || units < 1 || units > 20) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Units needed must be between 1 and 20.");
                    return;
                }
                if (neededBy == null || neededBy.isBefore(LocalDate.now())) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Needed-by date cannot be in the past.");
                    return;
                }
                if (ValidationUtil.isBlank(urgency)) urgency = isEmergency ? "CRITICAL_EMERGENCY" : "NORMAL";
                urgency = urgency.toUpperCase();
                if ("CRITICAL_EMERGENCY".equals(urgency) || "URGENT".equals(urgency)) {
                    isEmergency = true;
                }

                int requestId = bloodDAO.createRequest(
                        userId, patientName, bloodGroup.toUpperCase(), units,
                        hospital, city, phone, urgency, isEmergency, neededBy, notes);
                JsonUtil.sendCreated(resp,
                        "Blood request submitted (Pending donor verification). Compatible donors have been notified.",
                        Map.of("requestId", requestId));
            } else if (path.matches("^/requests/\\d+/respond$")) {
                if (!"DONOR".equals(role) || donorId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only registered Blood Donors can respond to requests.");
                    return;
                }
                int reqId = Integer.parseInt(path.split("/")[2]);
                String responseStatus = ValidationUtil.str(body, "responseStatus");
                boolean consentShared = ValidationUtil.boolVal(body, "consentShared", false);
                String message = ValidationUtil.str(body, "message");

                if (ValidationUtil.isBlank(responseStatus)
                        || !Set.of("INTERESTED", "ACCEPTED", "DECLINED", "COMPLETED").contains(responseStatus.toUpperCase())) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid donor response status.");
                    return;
                }
                bloodDAO.respondToRequest(reqId, donorId, fullName, responseStatus.toUpperCase(), consentShared, message);
                JsonUtil.sendSuccess(resp, "Your response has been recorded.", null);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown BloodLink endpoint.");
            }
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "BloodLink database error.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer donorId = (Integer) session.getAttribute("donorId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if (path.matches("^/requests/\\d+/status$")) {
                int reqId = Integer.parseInt(path.split("/")[2]);
                String status = ValidationUtil.str(body, "status");
                if (ValidationUtil.isBlank(status)
                        || !Set.of("PENDING", "ACCEPTED", "COMPLETED", "REJECTED").contains(status.toUpperCase())) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid request status.");
                    return;
                }
                boolean ok = bloodDAO.updateRequestStatus(reqId, status.toUpperCase(), userId, role);
                if (!ok) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Blood request not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Blood request updated to " + status.toUpperCase() + ".", null);
            } else if ("/donor-profile".equals(path)) {
                if (!"DONOR".equals(role) || donorId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Donor account required.");
                    return;
                }
                String avail = ValidationUtil.str(body, "availabilityStatus");
                boolean consent = ValidationUtil.boolVal(body, "consentContactSharing", false);
                if (ValidationUtil.isBlank(avail)
                        || !Set.of("AVAILABLE", "UNAVAILABLE", "TEMPORARILY_UNAVAILABLE", "PAUSED", "RECENTLY_DONATED").contains(avail.toUpperCase())) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid availability status.");
                    return;
                }
                if (body.containsKey("bloodGroup")) {
                    String bg = ValidationUtil.str(body, "bloodGroup");
                    String city = ValidationUtil.str(body, "city");
                    String state = ValidationUtil.str(body, "state");
                    String address = ValidationUtil.str(body, "address");
                    Integer age = ValidationUtil.intVal(body, "age");
                    Double weight = ValidationUtil.doubleVal(body, "weightKg");
                    String notes = ValidationUtil.str(body, "medicalEligibilityNotes");
                    if (!ValidationUtil.isValidBloodGroup(bg) || ValidationUtil.isBlank(city)) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid blood group and city are required.");
                        return;
                    }
                    donorDAO.updateDonorProfile(donorId, bg.toUpperCase(), city, state, address, avail.toUpperCase(), consent, age, weight, notes);
                } else {
                    donorDAO.updateAvailabilityAndConsent(donorId, avail.toUpperCase(), consent);
                }
                JsonUtil.sendSuccess(resp, "Donor preferences updated.", donorDAO.findByUserId(userId));
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown BloodLink endpoint.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update BloodLink data.");
        }
    }
}
