package com.medicare.servlet;

import com.medicare.config.DBConfig;
import com.medicare.dao.IdentityDAO;
import com.medicare.dao.UserDAO;
import com.medicare.util.JsonUtil;
import com.medicare.util.PasswordUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Handles authentication, registration, One-ID OTP contact checks, CSRF token issuance, and password management.
 */
public class AuthServlet extends HttpServlet {
    private static final SecureRandom CSRF_RNG = new SecureRandom();
    private final UserDAO userDAO = new UserDAO();
    private final IdentityDAO identityDAO = new IdentityDAO();

    private String ensureCsrfToken(HttpSession session, HttpServletResponse resp) {
        String tok = (String) session.getAttribute("csrfToken");
        if (tok == null || tok.isBlank()) {
            byte[] b = new byte[24];
            CSRF_RNG.nextBytes(b);
            tok = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
            session.setAttribute("csrfToken", tok);
        }
        resp.addHeader("Set-Cookie", "XSRF-TOKEN=" + tok + "; Path=/; SameSite=Lax");
        return tok;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getSubPath(req);
        if ("/me".equals(path)) {
            HttpSession session = req.getSession(false);
            if (session == null || session.getAttribute("userId") == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Not authenticated");
                return;
            }
            try {
                int userId = (Integer) session.getAttribute("userId");
                Map<String, Object> user = userDAO.findById(userId);
                if (user == null) {
                    session.invalidate();
                    JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Account not found");
                    return;
                }
                user.put("csrfToken", ensureCsrfToken(session, resp));
                JsonUtil.sendSuccess(resp, "Authenticated", user);
            } catch (SQLException e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to fetch profile");
            }
        } else {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown auth endpoint");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getSubPath(req);
        switch (path) {
            case "/login" -> handleLogin(req, resp);
            case "/register" -> handleRegister(req, resp);
            case "/register-otp/send" -> handleRegisterOtpSend(req, resp);
            case "/logout" -> handleLogout(req, resp);
            case "/forgot-password" -> handleForgotPassword(req, resp);
            case "/reset-password" -> handleResetPassword(req, resp);
            case "/change-password" -> handleChangePassword(req, resp);
            default -> JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown auth endpoint");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getSubPath(req);
        if ("/profile".equals(path)) {
            handleUpdateBasicProfile(req, resp);
        } else {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown auth endpoint");
        }
    }

    private void handleLogin(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String identifier = ValidationUtil.str(body, "identifier");
        String password = body.get("password") != null ? body.get("password").toString() : null;
        boolean rememberMe = ValidationUtil.boolVal(body, "rememberMe", false);

        if (ValidationUtil.isBlank(identifier) || ValidationUtil.isBlank(password)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Email/username and password are required.");
            return;
        }

        try {
            Map<String, Object> user = userDAO.findByUsernameOrEmail(identifier);
            if (user == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Invalid username/email or password.");
                return;
            }
            if (!Boolean.TRUE.equals(user.get("isActive")) || "SUSPENDED".equals(user.get("identityVerificationStatus"))) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Your account is deactivated or suspended. Contact Admin.");
                return;
            }
            String storedHash = (String) user.remove("passwordHash");
            if (!PasswordUtil.verifyPassword(password, storedHash)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Invalid username/email or password.");
                return;
            }

            // Prevent session fixation
            HttpSession oldSession = req.getSession(false);
            if (oldSession != null) {
                oldSession.invalidate();
            }
            HttpSession session = req.getSession(true);
            int timeoutSeconds = (rememberMe ? 7 * 24 * 60 : DBConfig.getSessionTimeoutMinutes()) * 60;
            session.setMaxInactiveInterval(timeoutSeconds);

            int userId = (Integer) user.get("userId");
            session.setAttribute("userId", userId);
            session.setAttribute("role", user.get("role"));
            session.setAttribute("fullName", user.get("fullName"));
            if (user.get("patientId") != null) session.setAttribute("patientId", user.get("patientId"));
            if (user.get("doctorId") != null) session.setAttribute("doctorId", user.get("doctorId"));
            if (user.get("donorId") != null) session.setAttribute("donorId", user.get("donorId"));

            user.put("csrfToken", ensureCsrfToken(session, resp));
            userDAO.updateLastLogin(userId);
            JsonUtil.sendSuccess(resp, "Login successful. Welcome back!", user);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Database connection failed. Ensure MySQL is running and configured.");
        }
    }

    private void handleRegister(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String username = ValidationUtil.str(body, "username");
        String email = ValidationUtil.str(body, "email");
        String password = body.get("password") != null ? body.get("password").toString() : null;
        String fullName = ValidationUtil.str(body, "fullName");
        String phone = ValidationUtil.str(body, "phone");
        String role = ValidationUtil.str(body, "role");
        String bloodGroup = ValidationUtil.str(body, "bloodGroup");
        String city = ValidationUtil.str(body, "city");
        String gender = ValidationUtil.str(body, "gender");
        String dob = ValidationUtil.str(body, "dateOfBirth");
        String otp = ValidationUtil.str(body, "otp");

        if (ValidationUtil.isBlank(fullName) || fullName.length() < 2) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Full name must be at least 2 characters.");
            return;
        }
        if (!ValidationUtil.isValidUsername(username)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Username must be 3-40 characters (letters, numbers, dot, underscore, hyphen).");
            return;
        }
        if (!ValidationUtil.isValidEmail(email)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Please provide a valid email address.");
            return;
        }
        if (ValidationUtil.isBlank(password) || password.length() < 6) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Password must be at least 6 characters.");
            return;
        }
        if (!ValidationUtil.isValidPhone(phone)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Please provide a valid phone number.");
            return;
        }

        if (ValidationUtil.isBlank(role)) role = "PATIENT";
        role = role.toUpperCase();
        if (!"PATIENT".equals(role) && !"DONOR".equals(role)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Self-registration is available for Patients and Blood Donors.");
            return;
        }
        if ("DONOR".equals(role) && !ValidationUtil.isValidBloodGroup(bloodGroup)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid blood group is required for Blood Donors.");
            return;
        }
        if (!ValidationUtil.isBlank(bloodGroup) && !ValidationUtil.isValidBloodGroup(bloodGroup)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid blood group selected.");
            return;
        }
        if (!ValidationUtil.isBlank(dob) && ValidationUtil.parseDate(dob) == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid date of birth format (YYYY-MM-DD).");
            return;
        }

        try {
            if (userDAO.existsUsernameOrEmail(username, email)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT, "Username or email is already registered.");
                return;
            }
            boolean contactVerified = false;
            if (!ValidationUtil.isBlank(otp)) {
                contactVerified = identityDAO.verifyIdentityOtp(null, "PHONE", phone, otp, null, req.getRemoteAddr());
            }
            String hash = PasswordUtil.hashPassword(password);
            int userId = userDAO.registerPatientOrDonor(
                    username, email, hash, fullName, phone, role,
                    bloodGroup != null ? bloodGroup.toUpperCase() : null, city, gender, dob, contactVerified);
            Map<String, Object> created = userDAO.findById(userId);
            JsonUtil.sendCreated(resp, "Registration successful! MediCare One-ID assigned.", created);
        } catch (IllegalArgumentException | IllegalStateException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Registration failed due to database error.");
        }
    }

    private void handleRegisterOtpSend(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String phone = ValidationUtil.str(body, "phone");
        if (!ValidationUtil.isValidPhone(phone)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Please provide a valid mobile number.");
            return;
        }
        try {
            Map<String, Object> sent = identityDAO.sendIdentityOtp(null, null, "PHONE", phone, req.getRemoteAddr());
            JsonUtil.sendSuccess(resp, "If eligible, a 6-digit verification OTP has been dispatched to " + sent.get("maskedContact") + ".", sent);
        } catch (IllegalStateException ise) {
            JsonUtil.sendError(resp, 429, ise.getMessage());
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to send OTP.");
        }
    }

    private void handleLogout(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        JsonUtil.sendSuccess(resp, "Logged out safely.", null);
    }

    private void handleUpdateBasicProfile(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String fullName = ValidationUtil.str(body, "fullName");
        String phone = ValidationUtil.str(body, "phone");

        if (ValidationUtil.isBlank(fullName) || !ValidationUtil.isValidPhone(phone)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Valid full name and phone number are required.");
            return;
        }
        try {
            userDAO.updateUserBasic(userId, fullName, phone);
            session.setAttribute("fullName", fullName);
            JsonUtil.sendSuccess(resp, "Account details updated.", userDAO.findById(userId));
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update account details.");
        }
    }

    private void handleChangePassword(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String currentPassword = body.get("currentPassword") != null ? body.get("currentPassword").toString() : null;
        String newPassword = body.get("newPassword") != null ? body.get("newPassword").toString() : null;

        if (ValidationUtil.isBlank(currentPassword) || ValidationUtil.isBlank(newPassword) || newPassword.length() < 6) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Current password and a new password (min 6 chars) are required.");
            return;
        }
        try {
            String stored = userDAO.getPasswordHashById(userId);
            if (!PasswordUtil.verifyPassword(currentPassword, stored)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Current password is incorrect.");
                return;
            }
            userDAO.updatePassword(userId, PasswordUtil.hashPassword(newPassword));
            JsonUtil.sendSuccess(resp, "Password updated successfully.", null);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Unable to change password.");
        }
    }

    private void handleForgotPassword(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String identifier = ValidationUtil.str(body, "identifier");
        if (ValidationUtil.isBlank(identifier)) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Enter your email or username.");
            return;
        }
        try {
            Map<String, Object> user = userDAO.findByUsernameOrEmail(identifier);
            if (user == null) {
                // Safe generic message without leaking user existence, or clear local demo flow
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "No matching account found.");
                return;
            }
            String code = userDAO.createPasswordResetCode((Integer) user.get("userId"));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("verificationCode", code);
            data.put("expiresMinutes", 15);
            JsonUtil.sendSuccess(resp, "Verification code generated (valid for 15 minutes).", data);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Could not generate reset code.");
        }
    }

    private void handleResetPassword(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> body = JsonUtil.readJsonBody(req);
        String identifier = ValidationUtil.str(body, "identifier");
        String code = ValidationUtil.str(body, "code");
        String newPassword = body.get("newPassword") != null ? body.get("newPassword").toString() : null;

        if (ValidationUtil.isBlank(identifier) || ValidationUtil.isBlank(code)
                || ValidationUtil.isBlank(newPassword) || newPassword.length() < 6) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                    "Identifier, verification code, and new password (min 6 chars) are required.");
            return;
        }
        try {
            Integer userId = userDAO.verifyAndConsumeResetCode(identifier, code);
            if (userId == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Invalid or expired verification code.");
                return;
            }
            userDAO.updatePassword(userId, PasswordUtil.hashPassword(newPassword));
            JsonUtil.sendSuccess(resp, "Password reset successfully. Please log in.", null);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to reset password.");
        }
    }

    private String getSubPath(HttpServletRequest req) {
        String p = req.getPathInfo();
        return p == null ? "" : p;
    }
}
