package com.medicare.servlet;

import com.medicare.dao.VideoConsultationDAO;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.Part;

import java.io.IOException;
import java.io.InputStream;
import java.sql.SQLException;
import java.util.Map;

/**
 * Feature 5: Secure Video Consultation Rooms, Informed Consent, WebRTC Signaling,
 * Waiting Room Admission, Lifecycle State & HealthCard Digital Prescription Integration.
 */
@MultipartConfig(
        fileSizeThreshold = 1024 * 128,
        maxFileSize = 5 * 1024 * 1024,
        maxRequestSize = 6 * 1024 * 1024
)
public class VideoConsultationServlet extends HttpServlet {
    private final VideoConsultationDAO videoDAO = new VideoConsultationDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if (path.matches("^/\\d+/state$")) {
                int apptId = Integer.parseInt(path.split("/")[1]);
                long sinceSeq = 0;
                String sinceParam = req.getParameter("sinceSeq");
                if (sinceParam != null && !sinceParam.isBlank()) {
                    sinceSeq = Long.parseLong(sinceParam);
                }
                Map<String, Object> state = videoDAO.pollRoomState(apptId, userId, role, sinceSeq);
                JsonUtil.sendSuccess(resp, "Video room state", state);
            } else if (path.matches("^/\\d+/prescriptions$")) {
                int apptId = Integer.parseInt(path.split("/")[1]);
                if (!"ADMIN".equals(role)) {
                    videoDAO.pollRoomState(apptId, userId, role, 0);
                }
                JsonUtil.sendSuccess(resp, "Prescriptions loaded", videoDAO.listPrescriptionsForAppointment(apptId));
            } else if (path.matches("^/\\d+/audit$")) {
                int apptId = Integer.parseInt(path.split("/")[1]);
                JsonUtil.sendSuccess(resp, "Consultation audit trail loaded", videoDAO.listAuditLogsForAppointment(apptId, userId, role));
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown video consultation endpoint.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Video room database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        String ip = req.getRemoteAddr();

        try {
            if (path.matches("^/\\d+/consent$")) {
                if (!"PATIENT".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only the assigned patient can record consultation consent.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[1]);
                Map<String, Object> body = JsonUtil.readJsonBody(req);
                if (!ValidationUtil.boolVal(body, "accepted", false)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Explicit informed consent acceptance is required.");
                    return;
                }
                Map<String, Object> room = videoDAO.acceptConsent(apptId, userId, ip);
                JsonUtil.sendSuccess(resp, "Informed consent recorded securely.", room);
            } else if (path.matches("^/\\d+/join$")) {
                int apptId = Integer.parseInt(path.split("/")[1]);
                Map<String, Object> room = videoDAO.enterRoom(apptId, userId, role, "PATIENT".equals(role), ip);
                JsonUtil.sendSuccess(resp, "Entered secure video consultation room.", room);
            } else if (path.matches("^/\\d+/start$")) {
                if (!"DOCTOR".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only the assigned doctor can admit & start the consultation.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[1]);
                Map<String, Object> room = videoDAO.startAndAdmitConsultation(apptId, userId, ip);
                JsonUtil.sendSuccess(resp, "Video consultation started and patient admitted.", room);
            } else if (path.matches("^/\\d+/end$")) {
                if (!"DOCTOR".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only the assigned doctor can conclude the consultation.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[1]);
                Map<String, Object> body = JsonUtil.readJsonBody(req);
                String notes = ValidationUtil.str(body, "doctorNotes");
                Map<String, Object> room = videoDAO.endConsultation(apptId, userId, notes, ip);
                JsonUtil.sendSuccess(resp, "Video consultation ended, credentials invalidated, and duration archived.", room);
            } else if (path.matches("^/\\d+/fail$")) {
                int apptId = Integer.parseInt(path.split("/")[1]);
                Map<String, Object> body = JsonUtil.readJsonBody(req);
                String reason = ValidationUtil.str(body, "reason");
                Map<String, Object> room = videoDAO.markFailedConsultation(apptId, userId, role, reason, ip);
                JsonUtil.sendSuccess(resp, "Consultation failure recorded cleanly (not marked completed).", room);
            } else if (path.matches("^/\\d+/signal$")) {
                int apptId = Integer.parseInt(path.split("/")[1]);
                Map<String, Object> body = JsonUtil.readJsonBody(req);
                String roomToken = ValidationUtil.str(body, "roomAccessToken");
                String type = ValidationUtil.str(body, "type");
                Object payload = body.get("payload");
                if (ValidationUtil.isBlank(type)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Signal type is required.");
                    return;
                }
                videoDAO.postSignal(apptId, userId, role, roomToken, type, payload);
                JsonUtil.sendSuccess(resp, "Signal queued", null);
            } else if (path.matches("^/\\d+/prescription$")) {
                if (!"DOCTOR".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only authorized doctors can issue digital prescriptions.");
                    return;
                }
                int apptId = Integer.parseInt(path.split("/")[1]);
                String cType = req.getContentType() == null ? "" : req.getContentType().toLowerCase();
                String diagnosis = null, meds = null, dosage = null, duration = null, followUp = null, advice = null, fileName = null;
                boolean confirmed = true;
                byte[] bytes = null;
                if (cType.contains("multipart/form-data")) {
                    diagnosis = req.getParameter("diagnosisNotes");
                    meds = req.getParameter("medicationsSummary");
                    dosage = req.getParameter("dosageInstructions");
                    duration = req.getParameter("durationText");
                    followUp = req.getParameter("followUpDate");
                    advice = req.getParameter("clinicalAdvice");
                    String cParam = req.getParameter("doctorConfirmed");
                    if (cParam != null) confirmed = Boolean.parseBoolean(cParam);
                    Part filePart = req.getPart("file");
                    if (filePart != null && filePart.getSize() > 0) {
                        fileName = filePart.getSubmittedFileName();
                        if (filePart.getSize() > 5 * 1024 * 1024) {
                            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Prescription attachment exceeds 5 MB limit.");
                            return;
                        }
                        try (InputStream is = filePart.getInputStream()) {
                            bytes = is.readAllBytes();
                        }
                    }
                } else {
                    Map<String, Object> body = JsonUtil.readJsonBody(req);
                    diagnosis = ValidationUtil.str(body, "diagnosisNotes");
                    meds = ValidationUtil.str(body, "medicationsSummary");
                    dosage = ValidationUtil.str(body, "dosageInstructions");
                    duration = ValidationUtil.str(body, "durationText");
                    followUp = ValidationUtil.str(body, "followUpDate");
                    advice = ValidationUtil.str(body, "clinicalAdvice");
                    confirmed = ValidationUtil.boolVal(body, "doctorConfirmed", true);
                }
                Map<String, Object> rx = videoDAO.createDigitalPrescription(apptId, userId, diagnosis, meds,
                        dosage, duration, followUp, advice, confirmed, fileName, bytes, ip);
                JsonUtil.sendCreated(resp, "Digital prescription saved & linked to HealthCard!", rx);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown video consultation endpoint.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (IllegalStateException ise) {
            int code = ise.getMessage() != null && ise.getMessage().startsWith("Rate limit") ? 429 : HttpServletResponse.SC_CONFLICT;
            JsonUtil.sendError(resp, code, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Video consultation error.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        if (!path.matches("^/\\d+/prescription$")) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown video PUT endpoint.");
            return;
        }
        if (!"DOCTOR".equals(role)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only authorized doctors can modify digital prescriptions.");
            return;
        }
        int apptId = Integer.parseInt(path.split("/")[1]);
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        Integer rxId = ValidationUtil.intVal(body, "prescriptionId");
        if (rxId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "prescriptionId is required.");
            return;
        }
        try {
            Map<String, Object> updated = videoDAO.updateDigitalPrescription(
                    apptId, userId, rxId,
                    ValidationUtil.str(body, "diagnosisNotes"),
                    ValidationUtil.str(body, "medicationsSummary"),
                    ValidationUtil.str(body, "dosageInstructions"),
                    ValidationUtil.str(body, "durationText"),
                    ValidationUtil.str(body, "followUpDate"),
                    ValidationUtil.str(body, "clinicalAdvice"),
                    req.getRemoteAddr()
            );
            JsonUtil.sendSuccess(resp, "Digital prescription updated & audited.", updated);
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update prescription.");
        }
    }
}
