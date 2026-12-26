package com.medicare.servlet;

import com.medicare.config.DBConfig;
import com.medicare.dao.AppointmentDAO;
import com.medicare.dao.MedicalRecordDAO;
import com.medicare.dao.MedicineDAO;
import com.medicare.dao.PatientDAO;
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
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

/**
 * Module 4: HealthCard - Digital Patient Health Records & Authorization Servlet.
 */
@MultipartConfig(
        fileSizeThreshold = 1024 * 256,
        maxFileSize = 5 * 1024 * 1024,
        maxRequestSize = 6 * 1024 * 1024
)
public class HealthCardServlet extends HttpServlet {
    private final PatientDAO patientDAO = new PatientDAO();
    private final MedicalRecordDAO recordDAO = new MedicalRecordDAO();
    private final AppointmentDAO appointmentDAO = new AppointmentDAO();
    private final MedicineDAO medicineDAO = new MedicineDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if ("/authorized-patients".equals(path)) {
                if (!"DOCTOR".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Doctor role required.");
                    return;
                }
                Integer doctorId = (Integer) session.getAttribute("doctorId");
                JsonUtil.sendSuccess(resp, "Authorized patients loaded",
                        recordDAO.listAuthorizedPatientsForDoctor(doctorId));
                return;
            }

            if ("/authorizations".equals(path)) {
                if (!"PATIENT".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient role required.");
                    return;
                }
                Integer patientId = (Integer) session.getAttribute("patientId");
                JsonUtil.sendSuccess(resp, "Doctor authorizations loaded",
                        recordDAO.listAuthorizationsForPatient(patientId));
                return;
            }

            if (path.matches("^/download/\\d+$")) {
                int recordId = Integer.parseInt(path.split("/")[2]);
                handleDownload(session, resp, recordId);
                return;
            }

            Integer targetPatientId = resolveAuthorizedPatientId(session, req, resp);
            if (targetPatientId == null) return;

            switch (path) {
                case "/profile" -> {
                    Map<String, Object> profile = patientDAO.findByPatientId(targetPatientId);
                    JsonUtil.sendSuccess(resp, "HealthCard profile loaded", profile);
                }
                case "/records" -> JsonUtil.sendSuccess(resp, "Medical records loaded",
                        recordDAO.listForPatient(targetPatientId));
                case "/timeline" -> JsonUtil.sendSuccess(resp, "Medical timeline loaded",
                        recordDAO.getMedicalTimeline(targetPatientId));
                case "/summary" -> {
                    Map<String, Object> summary = new LinkedHashMap<>();
                    summary.put("patient", patientDAO.findByPatientId(targetPatientId));
                    summary.put("records", recordDAO.listForPatient(targetPatientId));
                    summary.put("appointments", appointmentDAO.listForPatient(targetPatientId));
                    summary.put("medicines", medicineDAO.listMedicines(targetPatientId));
                    summary.put("generatedAt", new Date().toString());
                    summary.put("disclaimer", "Archival patient summary only. Not a medical diagnosis or treatment plan.");
                    JsonUtil.sendSuccess(resp, "HealthCard summary generated", summary);
                }
                default -> JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown HealthCard endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "HealthCard database error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        if (!"/records".equals(path)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown HealthCard endpoint.");
            return;
        }
        if (!"PATIENT".equals(role)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only patients can upload records to their HealthCard.");
            return;
        }
        Integer patientId = (Integer) session.getAttribute("patientId");

        try {
            Part filePart = req.getPart("file");
            String title = req.getParameter("title");
            String category = req.getParameter("category");
            String recordDateStr = req.getParameter("recordDate");
            String hospitalOrLab = req.getParameter("hospitalOrLab");
            String notes = req.getParameter("notes");

            if (ValidationUtil.isBlank(title)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Report title is required.");
                return;
            }
            LocalDate recordDate = ValidationUtil.parseDate(recordDateStr);
            if (recordDate == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid report date (YYYY-MM-DD) is required.");
                return;
            }
            if (ValidationUtil.isBlank(category)) category = "LAB_REPORT";
            category = category.toUpperCase();
            if (!Set.of("LAB_REPORT", "PRESCRIPTION", "IMAGING", "DISCHARGE_SUMMARY", "VACCINATION", "OTHER").contains(category)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid medical record category.");
                return;
            }

            if (filePart == null || filePart.getSize() == 0) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Please attach a medical document file.");
                return;
            }
            if (filePart.getSize() > ValidationUtil.MAX_UPLOAD_BYTES) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "File size exceeds the 5 MB limit.");
                return;
            }

            String originalName = ValidationUtil.sanitizeFilename(filePart.getSubmittedFileName());
            if (!ValidationUtil.isAllowedFileExtension(originalName)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Unsupported file type. Allowed: PDF, PNG, JPG, JPEG, TXT, CSV.");
                return;
            }

            String storedName = UUID.randomUUID().toString().replace("-", "") + "_" + originalName;
            Path uploadDir = DBConfig.getUploadDirectory();
            Path dest = uploadDir.resolve(storedName).normalize();
            if (!dest.startsWith(uploadDir)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid file path.");
                return;
            }
            try (InputStream is = filePart.getInputStream()) {
                Files.copy(is, dest, StandardCopyOption.REPLACE_EXISTING);
            }

            String contentType = filePart.getContentType() != null ? filePart.getContentType() : "application/octet-stream";
            int recordId = recordDAO.createRecord(
                    patientId, userId, title.trim(), category, recordDate,
                    hospitalOrLab != null ? hospitalOrLab.trim() : null,
                    notes != null ? notes.trim() : null,
                    originalName, storedName, contentType, filePart.getSize());

            JsonUtil.sendCreated(resp, "Medical report securely uploaded to HealthCard.", Map.of("recordId", recordId));
        } catch (IllegalStateException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "File exceeds maximum upload limit (5 MB).");
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to save medical record.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        if (!"PATIENT".equals(role) || patientId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only patients can modify their HealthCard settings.");
            return;
        }

        Map<String, Object> body = JsonUtil.readJsonBody(req);
        try {
            if ("/profile".equals(path)) {
                String dob = ValidationUtil.str(body, "dateOfBirth");
                String gender = ValidationUtil.str(body, "gender");
                String bloodGroup = ValidationUtil.str(body, "bloodGroup");
                String allergies = ValidationUtil.str(body, "allergies");
                String chronic = ValidationUtil.str(body, "chronicConditions");
                String emergName = ValidationUtil.str(body, "emergencyContactName");
                String emergPhone = ValidationUtil.str(body, "emergencyContactPhone");
                String address = ValidationUtil.str(body, "address");
                String city = ValidationUtil.str(body, "city");
                Double height = ValidationUtil.doubleVal(body, "heightCm");
                Double weight = ValidationUtil.doubleVal(body, "weightKg");

                if (!ValidationUtil.isBlank(dob) && ValidationUtil.parseDate(dob) == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid date of birth format (YYYY-MM-DD).");
                    return;
                }
                if (!ValidationUtil.isBlank(bloodGroup) && !ValidationUtil.isValidBloodGroup(bloodGroup)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid blood group.");
                    return;
                }
                if (!ValidationUtil.isBlank(emergPhone) && !ValidationUtil.isValidPhone(emergPhone)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid emergency contact phone.");
                    return;
                }
                patientDAO.updateProfile(patientId, dob, gender,
                        bloodGroup != null ? bloodGroup.toUpperCase() : null,
                        allergies, chronic, emergName, emergPhone, address, city, height, weight);
                JsonUtil.sendSuccess(resp, "HealthCard profile updated.", patientDAO.findByPatientId(patientId));
            } else if ("/authorizations".equals(path)) {
                Integer doctorId = ValidationUtil.intVal(body, "doctorId");
                boolean authorized = ValidationUtil.boolVal(body, "isAuthorized", false);
                if (doctorId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "doctorId is required.");
                    return;
                }
                recordDAO.setDoctorAuthorization(patientId, doctorId, authorized);
                JsonUtil.sendSuccess(resp,
                        authorized ? "Doctor access authorized." : "Doctor access revoked.",
                        recordDAO.listAuthorizationsForPatient(patientId));
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown HealthCard endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update HealthCard.");
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        if (!"PATIENT".equals(role) || patientId == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only patients can delete their records.");
            return;
        }
        if (!path.matches("^/records/\\d+$")) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid record ID.");
            return;
        }
        int recordId = Integer.parseInt(path.split("/")[2]);
        try {
            String storedFile = recordDAO.deleteRecord(recordId, patientId);
            if (storedFile == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Record not found.");
                return;
            }
            Path p = DBConfig.getUploadDirectory().resolve(storedFile).normalize();
            if (p.startsWith(DBConfig.getUploadDirectory())) {
                Files.deleteIfExists(p);
            }
            JsonUtil.sendSuccess(resp, "Medical record deleted.", null);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to delete record.");
        }
    }

    private void handleDownload(HttpSession session, HttpServletResponse resp, int recordId)
            throws SQLException, IOException {
        Map<String, Object> record = recordDAO.findById(recordId);
        if (record == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Medical record not found.");
            return;
        }
        int recordPatientId = (Integer) record.get("patientId");
        String role = (String) session.getAttribute("role");
        boolean allowed = false;
        if ("PATIENT".equals(role)) {
            Integer myPid = (Integer) session.getAttribute("patientId");
            allowed = myPid != null && myPid == recordPatientId;
        } else if ("DOCTOR".equals(role)) {
            Integer myDid = (Integer) session.getAttribute("doctorId");
            allowed = myDid != null && recordDAO.isDoctorAuthorized(recordPatientId, myDid);
        }
        if (!allowed) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                    "Confidential medical record access denied. Patient authorization required.");
            return;
        }

        String storedName = (String) record.get("storedFileName");
        String originalName = (String) record.get("fileName");
        Path uploadDir = DBConfig.getUploadDirectory();
        Path file = uploadDir.resolve(storedName).normalize();
        if (!file.startsWith(uploadDir) || !Files.exists(file)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Stored report file not found on server.");
            return;
        }

        resp.setContentType((String) record.get("fileType"));
        resp.setHeader("Content-Disposition", "attachment; filename=\"" + originalName.replace("\"", "") + "\"");
        resp.setContentLengthLong(Files.size(file));
        try (InputStream is = Files.newInputStream(file); OutputStream os = resp.getOutputStream()) {
            is.transferTo(os);
        }
    }

    private Integer resolveAuthorizedPatientId(HttpSession session, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        String role = (String) session.getAttribute("role");
        if ("PATIENT".equals(role)) {
            Integer pid = (Integer) session.getAttribute("patientId");
            if (pid == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Patient profile missing.");
                return null;
            }
            String reqPidParam = req.getParameter("patientId");
            if (!ValidationUtil.isBlank(reqPidParam)) {
                try {
                    int reqPid = Integer.parseInt(reqPidParam.trim());
                    if (reqPid != pid) {
                        JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                                "Patients cannot access another patient's HealthCard.");
                        return null;
                    }
                } catch (NumberFormatException ignored) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid patientId parameter.");
                    return null;
                }
            }
            return pid;
        }
        if ("DOCTOR".equals(role)) {
            String pidParam = req.getParameter("patientId");
            if (ValidationUtil.isBlank(pidParam)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Select an authorized patient first.");
                return null;
            }
            int pid = Integer.parseInt(pidParam);
            Integer doctorId = (Integer) session.getAttribute("doctorId");
            if (doctorId == null || !recordDAO.isDoctorAuthorized(pid, doctorId)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                        "Patient authorization required to view protected medical records.");
                return null;
            }
            return pid;
        }
        JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                "Confidential medical records are restricted to the patient and authorized doctors.");
        return null;
    }
}
