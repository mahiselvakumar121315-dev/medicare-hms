package com.medicare.servlet;

import com.medicare.dao.MedicineDAO;
import com.medicare.dao.NotificationDAO;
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
 * Module 1: MediTrack - Smart Medicine Management Servlet.
 */
public class MediTrackServlet extends HttpServlet {
    private final MedicineDAO medicineDAO = new MedicineDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        Integer patientId = resolveTargetPatientId(session, req);
        if (patientId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                    "MediTrack is linked to patient profiles. Sign in as a Patient or select a patient.");
            return;
        }

        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        try {
            switch (path) {
                case "/medicines" -> JsonUtil.sendSuccess(resp, "Medicines loaded", medicineDAO.listMedicines(patientId));
                case "/timeline" -> {
                    String dateStr = req.getParameter("date");
                    LocalDate date = ValidationUtil.isBlank(dateStr) ? LocalDate.now() : ValidationUtil.parseDate(dateStr);
                    if (date == null) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid date format (YYYY-MM-DD).");
                        return;
                    }
                    JsonUtil.sendSuccess(resp, "Daily timeline loaded", medicineDAO.getDailyTimeline(patientId, date));
                }
                case "/history" -> JsonUtil.sendSuccess(resp, "History loaded", medicineDAO.getHistory(patientId, 100));
                case "/report" -> {
                    int days = 7;
                    String daysParam = req.getParameter("days");
                    if ("30".equals(daysParam)) days = 30;
                    Map<String, Object> report = medicineDAO.getAdherenceReport(patientId, days);
                    report.put("lowStockMedicines", medicineDAO.listMedicines(patientId).stream()
                            .filter(m -> Boolean.TRUE.equals(m.get("lowStock"))).toList());
                    JsonUtil.sendSuccess(resp, "Report loaded", report);
                }
                default -> JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown MediTrack endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "MediTrack database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        int userId = (Integer) session.getAttribute("userId");

        if (!"PATIENT".equals(role) || patientId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only patients can modify their medicine schedules.");
            return;
        }

        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            switch (path) {
                case "/medicines" -> handleAddMedicine(resp, patientId, userId, body);
                case "/log" -> handleLogDose(resp, patientId, userId, body);
                case "/restock" -> handleRestock(resp, patientId, body);
                default -> JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown MediTrack endpoint.");
            }
        } catch (IllegalStateException | IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to process MediTrack request.");
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");

        if (!"PATIENT".equals(role) || patientId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only patients can delete their medicines.");
            return;
        }

        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if (!path.matches("^/medicines/\\d+$")) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid medicine ID.");
            return;
        }
        int medId = Integer.parseInt(path.split("/")[2]);
        try {
            boolean deleted = medicineDAO.deleteMedicine(medId, patientId);
            if (!deleted) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Medicine not found.");
                return;
            }
            JsonUtil.sendSuccess(resp, "Medicine schedule removed.", null);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to delete medicine.");
        }
    }

    private void handleAddMedicine(HttpServletResponse resp, int patientId, int userId,
                                   Map<String, Object> body) throws IOException, SQLException {
        String name = ValidationUtil.str(body, "medicineName");
        String dosage = ValidationUtil.str(body, "dosage");
        String formType = ValidationUtil.str(body, "formType");
        String frequency = ValidationUtil.str(body, "frequency");
        String instructions = ValidationUtil.str(body, "instructions");
        Integer stockQty = ValidationUtil.intVal(body, "stockQuantity");
        Integer refillThreshold = ValidationUtil.intVal(body, "refillThreshold");
        LocalDate startDate = ValidationUtil.parseDate(ValidationUtil.str(body, "startDate"));
        LocalDate endDate = ValidationUtil.parseDate(ValidationUtil.str(body, "endDate"));

        if (ValidationUtil.isBlank(name)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Medicine name is mandatory.");
            return;
        }
        if (!ValidationUtil.isValidDosage(dosage)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Please enter a valid dosage (e.g., 500 mg, 10 ml, 1 tablet).");
            return;
        }
        if (ValidationUtil.isBlank(frequency)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Frequency is required.");
            return;
        }
        if (startDate == null || endDate == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid start date and end date are required.");
            return;
        }
        if (endDate.isBefore(startDate)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "End date cannot be earlier than start date.");
            return;
        }
        if (stockQty == null || stockQty < 0) stockQty = 30;
        if (refillThreshold == null || refillThreshold < 0) refillThreshold = 5;
        if (ValidationUtil.isBlank(formType)) formType = "Tablet";

        List<String> timings = new ArrayList<>();
        Object rawTimings = body.get("timings");
        if (rawTimings instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && ValidationUtil.parseTime(item.toString()) != null) {
                    timings.add(item.toString().trim().substring(0, 5));
                }
            }
        }
        if (timings.isEmpty()) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "At least one valid medicine timing (HH:mm) is required.");
            return;
        }
        // Deduplicate timings in the same request
        timings = new ArrayList<>(new LinkedHashSet<>(timings));

        int medId = medicineDAO.addMedicineWithSchedules(
                patientId, name, dosage, formType, frequency, instructions,
                stockQty, refillThreshold, startDate, endDate, timings);

        new NotificationDAO().create(userId, "MEDICINE_REMINDER",
                "Schedule Added: " + name,
                name + " (" + dosage + ") scheduled at " + String.join(", ", timings) + " from " + startDate + " to " + endDate + ".",
                "meditrack");

        JsonUtil.sendCreated(resp, "Medicine & reminders scheduled successfully.", Map.of("medicineId", medId));
    }

    private void handleLogDose(HttpServletResponse resp, int patientId, int userId,
                               Map<String, Object> body) throws IOException, SQLException {
        Integer scheduleId = ValidationUtil.intVal(body, "scheduleId");
        String status = ValidationUtil.str(body, "status");
        String dateStr = ValidationUtil.str(body, "date");
        String notes = ValidationUtil.str(body, "notes");

        LocalDate date = ValidationUtil.isBlank(dateStr) ? LocalDate.now() : ValidationUtil.parseDate(dateStr);
        if (scheduleId == null || date == null || ValidationUtil.isBlank(status)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Schedule ID, date, and status are required.");
            return;
        }
        status = status.toUpperCase();
        if (!Set.of("TAKEN", "MISSED", "SKIPPED", "PENDING").contains(status)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid dose status.");
            return;
        }
        Map<String, Object> result = medicineDAO.logDose(scheduleId, patientId, userId, date, status, notes);
        JsonUtil.sendSuccess(resp, "Dose marked as " + status + ".", result);
    }

    private void handleRestock(HttpServletResponse resp, int patientId, Map<String, Object> body) throws IOException, SQLException {
        Integer medicineId = ValidationUtil.intVal(body, "medicineId");
        Integer addUnits = ValidationUtil.intVal(body, "addUnits");
        if (medicineId == null || addUnits == null || addUnits <= 0 || addUnits > 1000) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid medicine ID and refill units (1-1000) are required.");
            return;
        }
        boolean ok = medicineDAO.restockMedicine(medicineId, patientId, addUnits);
        if (!ok) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Medicine not found.");
            return;
        }
        JsonUtil.sendSuccess(resp, "Medicine stock replenished by " + addUnits + " units.", null);
    }

    private Integer resolveTargetPatientId(HttpSession session, HttpServletRequest req) {
        String role = (String) session.getAttribute("role");
        if ("PATIENT".equals(role)) {
            return (Integer) session.getAttribute("patientId");
        }
        if ("ADMIN".equals(role)) {
            String pid = req.getParameter("patientId");
            if (!ValidationUtil.isBlank(pid)) {
                try { return Integer.parseInt(pid); } catch (NumberFormatException ignored) {}
            }
        }
        return null;
    }
}
