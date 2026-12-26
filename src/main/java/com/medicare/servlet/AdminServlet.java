package com.medicare.servlet;

import com.medicare.dao.DoctorDAO;
import com.medicare.dao.DonorCalendarDAO;
import com.medicare.dao.DonorDAO;
import com.medicare.dao.PatientDAO;
import com.medicare.dao.SmartQueueDAO;
import com.medicare.dao.UserDAO;
import com.medicare.dao.VideoConsultationDAO;
import com.medicare.dao.VoiceAssistantDAO;
import com.medicare.util.JsonUtil;
import com.medicare.util.PasswordUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

/**
 * Administrator management API for users, doctors, patients, and blood donors.
 */
public class AdminServlet extends HttpServlet {
    private final UserDAO userDAO = new UserDAO();
    private final PatientDAO patientDAO = new PatientDAO();
    private final DoctorDAO doctorDAO = new DoctorDAO();
    private final DonorDAO donorDAO = new DonorDAO();
    private final SmartQueueDAO smartQueueDAO = new SmartQueueDAO();
    private final VideoConsultationDAO videoDAO = new VideoConsultationDAO();
    private final DonorCalendarDAO donorCalDAO = new DonorCalendarDAO();
    private final VoiceAssistantDAO voiceDAO = new VoiceAssistantDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        try {
            if ("/blood-moderate".equals(path)) {
            Map<String, Object> body = JsonUtil.readJsonBody(req);
            Integer repId = ValidationUtil.intVal(body, "reportId");
            String status = ValidationUtil.str(body, "status");
            String note = ValidationUtil.str(body, "adminNote");
            boolean flagReq = ValidationUtil.boolVal(body, "flagRequest", false);
            if (repId == null || ValidationUtil.isBlank(status)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "reportId and moderation status required.");
                return;
            }
            try {
                donorCalDAO.adminModerateReport(repId, status.toUpperCase(), note, flagReq);
                JsonUtil.sendSuccess(resp, "Abuse report moderated.", null);
            } catch (IllegalArgumentException iae) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, iae.getMessage());
            } catch (SQLException e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Moderation error.");
            }
            return;
        }
        if (path.matches("^/doctors/\\d+/schedule$")) {
                int docId = Integer.parseInt(path.split("/")[2]);
                JsonUtil.sendSuccess(resp, "Doctor date schedules loaded", doctorDAO.getDoctorSchedules(docId));
                return;
            }
            if (path.matches("^/doctors/\\d+/status-history$")) {
                int docId = Integer.parseInt(path.split("/")[2]);
                JsonUtil.sendSuccess(resp, "Doctor status history loaded", doctorDAO.getStatusHistory(docId));
                return;
            }
            switch (path) {
                case "/users" -> JsonUtil.sendSuccess(resp, "Users loaded", userDAO.listAllUsers());
                case "/patients" -> JsonUtil.sendSuccess(resp, "Patients loaded", patientDAO.listAllPatients());
                case "/doctors" -> JsonUtil.sendSuccess(resp, "Doctors loaded", doctorDAO.searchDoctors(null, null, null));
                case "/donors" -> JsonUtil.sendSuccess(resp, "Donors loaded", donorDAO.searchDonors(null, null, false, true));
                case "/compensation-policy" -> JsonUtil.sendSuccess(resp, "Delay compensation policy loaded", smartQueueDAO.getCompensationPolicy());
                case "/compensations" -> JsonUtil.sendSuccess(resp, "Delay compensation history loaded", smartQueueDAO.listAllCompensations());
                case "/video-config" -> JsonUtil.sendSuccess(resp, "Video consultation settings loaded", videoDAO.getVideoConfig());
                case "/video-reports" -> JsonUtil.sendSuccess(resp, "Video consultation reports & audit logs", videoDAO.getVideoReports());
                case "/blood-overview" -> JsonUtil.sendSuccess(resp, "Blood donor availability & moderation overview", donorCalDAO.getAdminBloodOverview());
                case "/voice-overview" -> JsonUtil.sendSuccess(resp, "Voice assistant overview", voiceDAO.getAdminVoiceOverview());
                default -> JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown admin endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Admin database query failed.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        if ("/blood-moderate".equals(path)) {
            Map<String, Object> body = JsonUtil.readJsonBody(req);
            Integer repId = ValidationUtil.intVal(body, "reportId");
            String status = ValidationUtil.str(body, "status");
            String note = ValidationUtil.str(body, "adminNote");
            boolean flagReq = ValidationUtil.boolVal(body, "flagRequest", false);
            if (repId == null || ValidationUtil.isBlank(status)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "reportId and moderation status required.");
                return;
            }
            try {
                donorCalDAO.adminModerateReport(repId, status.toUpperCase(), note, flagReq);
                JsonUtil.sendSuccess(resp, "Abuse report moderated.", null);
            } catch (IllegalArgumentException iae) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, iae.getMessage());
            } catch (SQLException e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Moderation error.");
            }
            return;
        }
        if (path.matches("^/doctors/\\d+/schedule$")) {
            int docId = Integer.parseInt(path.split("/")[2]);
            HttpSession session = req.getSession(false);
            int adminUserId = (Integer) session.getAttribute("userId");
            Map<String, Object> body = JsonUtil.readJsonBody(req);
            String date = ValidationUtil.str(body, "scheduleDate");
            String start = ValidationUtil.str(body, "startTime");
            String end = ValidationUtil.str(body, "endTime");
            String bStart = ValidationUtil.str(body, "breakStart");
            String bEnd = ValidationUtil.str(body, "breakEnd");
            String type = ValidationUtil.str(body, "scheduleType");
            String note = ValidationUtil.str(body, "note");
            if (ValidationUtil.parseDate(date) == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid scheduleDate is required.");
                return;
            }
            try {
                doctorDAO.saveDoctorSchedule(docId, date, start, end, bStart, bEnd, type, note, adminUserId);
                JsonUtil.sendCreated(resp, "Doctor schedule updated and affected patients notified.", doctorDAO.getDoctorSchedules(docId));
            } catch (IllegalArgumentException iae) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, iae.getMessage());
            } catch (SQLException e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to save doctor schedule.");
            }
            return;
        }
        if (!"/doctors".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown admin endpoint.");
            return;
        }
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String username = ValidationUtil.str(body, "username");
        String email = ValidationUtil.str(body, "email");
        String password = body.get("password") != null ? body.get("password").toString() : null;
        String fullName = ValidationUtil.str(body, "fullName");
        String phone = ValidationUtil.str(body, "phone");
        String specialization = ValidationUtil.str(body, "specialization");
        String qualification = ValidationUtil.str(body, "qualification");
        Integer exp = ValidationUtil.intVal(body, "experienceYears");
        Double fee = ValidationUtil.doubleVal(body, "consultationFee");
        String department = ValidationUtil.str(body, "department");
        String bio = ValidationUtil.str(body, "bio");
        String wing = ValidationUtil.str(body, "hospitalWing");

        if (!ValidationUtil.isValidUsername(username) || !ValidationUtil.isValidEmail(email)
                || ValidationUtil.isBlank(password) || password.length() < 6
                || ValidationUtil.isBlank(fullName) || !ValidationUtil.isValidPhone(phone)
                || ValidationUtil.isBlank(specialization) || ValidationUtil.isBlank(qualification)
                || ValidationUtil.isBlank(department)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "All doctor account and specialization fields are required (min 6 char password).");
            return;
        }
        if (exp == null || exp < 0) exp = 1;
        if (fee == null || fee < 0) fee = 800.0;

        try {
            if (userDAO.existsUsernameOrEmail(username, email)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, "Username or email already exists.");
                return;
            }
            int userId = userDAO.createDoctorByAdmin(
                    username, email, PasswordUtil.hashPassword(password),
                    fullName, phone, specialization, qualification, exp, fee, department, bio, wing);
            JsonUtil.sendCreated(resp, "Doctor account created with default Mon-Fri availability.", userDAO.findById(userId));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to create doctor.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        HttpSession session = req.getSession(false);
        int currentAdminId = (Integer) session.getAttribute("userId");
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if ("/compensation-policy".equals(path)) {
                boolean enabled = ValidationUtil.boolVal(body, "isEnabled", true);
                Integer threshold = ValidationUtil.intVal(body, "delayThresholdMinutes");
                Double amount = ValidationUtil.doubleVal(body, "compensationAmount");
                String compType = ValidationUtil.str(body, "compensationType");
                Integer maxPer = ValidationUtil.intVal(body, "maxPerAppointment");
                if (threshold == null) threshold = 30;
                if (amount == null) amount = 50.0;
                if (maxPer == null) maxPer = 1;
                Map<String, Object> updated = smartQueueDAO.updateCompensationPolicy(
                        enabled, threshold, amount, compType, maxPer, currentAdminId);
                JsonUtil.sendSuccess(resp, "Delay compensation policy updated.", updated);
                return;
            }
            if (path.matches("^/doctors/\\d+/status-override$")) {
                int docId = Integer.parseInt(path.split("/")[2]);
                String status = ValidationUtil.str(body, "liveStatus");
                Integer delayMins = ValidationUtil.intVal(body, "delayMinutes");
                String note = ValidationUtil.str(body, "note");
                Map<String, Object> doc = doctorDAO.updateDoctorLiveStatus(
                        docId, status, delayMins != null ? delayMins : 0,
                        (note != null && !note.isBlank() ? note : "Admin status override"),
                        currentAdminId, true);
                JsonUtil.sendSuccess(resp, "Doctor live status overridden & audited.", doc);
                return;
            }
            if (path.matches("^/doctors/\\d+/video-support$")) {
                int docId = Integer.parseInt(path.split("/")[2]);
                boolean supIn = ValidationUtil.boolVal(body, "supportsInPerson", true);
                boolean supVid = ValidationUtil.boolVal(body, "supportsVideo", true);
                Map<String, Object> doc = doctorDAO.updateVideoSupport(docId, supIn, supVid);
                JsonUtil.sendSuccess(resp, "Doctor consultation modes updated.", doc);
                return;
            }
            if ("/video-config".equals(path)) {
                Integer joinBefore = ValidationUtil.intVal(body, "joinWindowBeforeMinutes");
                Integer joinAfter = ValidationUtil.intVal(body, "joinWindowAfterMinutes");
                Integer expiryMins = ValidationUtil.intVal(body, "sessionExpiryMinutes");
                boolean reqConsent = ValidationUtil.boolVal(body, "requirePatientConsent", true);
                boolean enabled = ValidationUtil.boolVal(body, "videoServiceEnabled", true);
                String stunUrl = ValidationUtil.str(body, "stunServerUrl");
                String turnUrl = ValidationUtil.str(body, "turnServerUrl");
                Map<String, Object> updated = videoDAO.updateVideoConfig(
                        joinBefore != null ? joinBefore : 15,
                        joinAfter != null ? joinAfter : 90,
                        expiryMins != null ? expiryMins : 90,
                        reqConsent, enabled, stunUrl, turnUrl, currentAdminId);
                JsonUtil.sendSuccess(resp, "Video consultation global configuration updated.", updated);
                return;
            }
            if (!path.matches("^/users/\\d+/status$")) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown admin endpoint.");
                return;
            }
            int targetUserId = Integer.parseInt(path.split("/")[2]);
            boolean active = ValidationUtil.boolVal(body, "isActive", true);

            if (targetUserId == currentAdminId && !active) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "You cannot deactivate your own Admin account.");
                return;
            }
            boolean ok = userDAO.setUserActive(targetUserId, active);
            if (!ok) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "User not found.");
                return;
            }
            JsonUtil.sendSuccess(resp, "User account " + (active ? "activated" : "deactivated") + ".", null);
        } catch (IllegalArgumentException iae) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, iae.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Admin update failed.");
        }
    }
}
