package com.medicare.servlet;

import com.medicare.dao.IdentityDAO;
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
 * MediCare One-ID Unified Identity, Revocable QR Tokens, Contact OTP & Audit Servlet.
 * Routes under /api/identity/*
 */
public class IdentityServlet extends HttpServlet {
    private final IdentityDAO identityDAO = new IdentityDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if ("/me".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "MediCare One-ID belongs to Patient accounts.");
                    return;
                }
                Map<String, Object> id = identityDAO.getIdentitySummary(patientId);
                JsonUtil.sendSuccess(resp, "MediCare One-ID loaded", id);
            } else if ("/qr".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                int userId = (Integer) session.getAttribute("userId");
                String purpose = req.getParameter("purpose");
                Map<String, Object> qr = identityDAO.issueRevocableQrToken(patientId, userId, purpose, 60, req.getRemoteAddr());
                JsonUtil.sendSuccess(resp, "Revocable One-ID QR issued", qr);
            } else if ("/admin/overview".equals(path)) {
                if (!"ADMIN".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Administrator access required.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "One-ID administration overview", identityDAO.getAdminOverview());
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown identity endpoint.");
            }
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Identity service error.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String role = (String) session.getAttribute("role");
        int userId = (Integer) session.getAttribute("userId");
        Integer patientId = (Integer) session.getAttribute("patientId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String ip = req.getRemoteAddr();

        try {
            if ("/qr".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Only the patient may generate their One-ID QR token.");
                    return;
                }
                String purpose = ValidationUtil.str(body, "purpose");
                Integer mins = ValidationUtil.intVal(body, "validMinutes");
                Map<String, Object> qr = identityDAO.issueRevocableQrToken(patientId, userId, purpose, mins != null ? mins : 60, ip);
                JsonUtil.sendCreated(resp, "Temporary One-ID QR token created.", qr);
            } else if ("/qr/revoke".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                Integer qrId = ValidationUtil.intVal(body, "qrId");
                int cnt = identityDAO.revokeQrTokens(patientId, qrId, userId, role, ip);
                JsonUtil.sendSuccess(resp, "Revoked " + cnt + " active QR token(s).", Map.of("revokedCount", cnt));
            } else if ("/qr/scan".equals(path)) {
                String token = ValidationUtil.str(body, "qrToken");
                Map<String, Object> res = identityDAO.scanQrToken(token, userId, role, ip);
                JsonUtil.sendSuccess(resp, "MediCare One-ID verified.", res);
            } else if ("/verify/send-otp".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                String contactType = ValidationUtil.str(body, "contactType");
                String contact = ValidationUtil.str(body, "contact");
                Map<String, Object> sent = identityDAO.sendIdentityOtp(patientId, userId, contactType, contact, ip);
                JsonUtil.sendSuccess(resp, "Verification OTP sent to " + sent.get("maskedContact"), sent);
            } else if ("/verify/confirm-otp".equals(path)) {
                if (!"PATIENT".equals(role) || patientId == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Patient access required.");
                    return;
                }
                String contactType = ValidationUtil.str(body, "contactType");
                String contact = ValidationUtil.str(body, "contact");
                String otp = ValidationUtil.str(body, "otp");
                identityDAO.verifyIdentityOtp(patientId, contactType, contact, otp, userId, ip);
                JsonUtil.sendSuccess(resp, "Identity contact verified! MediCare One-ID status is now VERIFIED.", identityDAO.getIdentitySummary(patientId));
            } else if ("/admin/update".equals(path)) {
                if (!"ADMIN".equals(role)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Administrator access required.");
                    return;
                }
                Integer targetPatId = ValidationUtil.intVal(body, "patientId");
                String status = ValidationUtil.str(body, "verificationStatus");
                boolean dupReport = ValidationUtil.boolVal(body, "duplicateReported", false);
                String notes = ValidationUtil.str(body, "notes");
                if (targetPatId == null || ValidationUtil.isBlank(status)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "patientId and verificationStatus are required.");
                    return;
                }
                identityDAO.adminUpdateIdentityStatus(targetPatId, status.toUpperCase(), dupReport, notes, userId, ip);
                JsonUtil.sendSuccess(resp, "Patient identity updated & logged in audit trail.", null);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown identity endpoint.");
            }
        } catch (SecurityException se) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, se.getMessage());
        } catch (IllegalArgumentException iae) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, iae.getMessage());
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, ise.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Identity operation failed.");
        }
    }
}
