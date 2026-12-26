package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.util.*;

/**
 * JDBC Data Access Object for users, authentication, and password reset codes.
 */
public class UserDAO {

    public Map<String, Object> findByUsernameOrEmail(String identifier) throws SQLException {
        String sql = """
            SELECT u.user_id, u.username, u.email, u.password_hash, u.full_name, u.phone,
                   u.role, u.is_active, u.avatar_color, u.created_at, u.last_login_at,
                   p.patient_id, d.doctor_id, dn.donor_id,
                   pi.medicare_id, pi.verification_status, ulp.language_code, utp.theme_mode
            FROM users u
            LEFT JOIN patients p ON u.user_id = p.user_id
            LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id
            LEFT JOIN user_language_preferences ulp ON u.user_id = ulp.user_id
            LEFT JOIN user_theme_preferences utp ON u.user_id = utp.user_id
            LEFT JOIN doctors d  ON u.user_id = d.user_id
            LEFT JOIN donors dn  ON u.user_id = dn.user_id
            WHERE u.username = ? OR u.email = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, identifier);
            ps.setString(2, identifier);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapUserRow(rs, true) : null;
            }
        }
    }

    public Map<String, Object> findById(int userId) throws SQLException {
        String sql = """
            SELECT u.user_id, u.username, u.email, u.password_hash, u.full_name, u.phone,
                   u.role, u.is_active, u.avatar_color, u.created_at, u.last_login_at,
                   p.patient_id, d.doctor_id, dn.donor_id,
                   pi.medicare_id, pi.verification_status, ulp.language_code, utp.theme_mode
            FROM users u
            LEFT JOIN patients p ON u.user_id = p.user_id
            LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id
            LEFT JOIN user_language_preferences ulp ON u.user_id = ulp.user_id
            LEFT JOIN user_theme_preferences utp ON u.user_id = utp.user_id
            LEFT JOIN doctors d  ON u.user_id = d.user_id
            LEFT JOIN donors dn  ON u.user_id = dn.user_id
            WHERE u.user_id = ?
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapUserRow(rs, false) : null;
            }
        }
    }

    public String getPasswordHashById(int userId) throws SQLException {
        String sql = "SELECT password_hash FROM users WHERE user_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("password_hash") : null;
            }
        }
    }

    public boolean existsUsernameOrEmail(String username, String email) throws SQLException {
        String sql = "SELECT 1 FROM users WHERE username = ? OR email = ? LIMIT 1";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.setString(2, email);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public int registerPatientOrDonor(String username, String email, String passwordHash,
                                      String fullName, String phone, String role,
                                      String bloodGroup, String city, String gender, String dob) throws SQLException {
        return registerPatientOrDonor(username, email, passwordHash, fullName, phone, role, bloodGroup, city, gender, dob, false);
    }

    public int registerPatientOrDonor(String username, String email, String passwordHash,
                                      String fullName, String phone, String role,
                                      String bloodGroup, String city, String gender, String dob,
                                      boolean contactVerified) throws SQLException {
        String insertUser = """
            INSERT INTO users (username, email, password_hash, full_name, phone, role, is_active, avatar_color)
            VALUES (?, ?, ?, ?, ?, ?, TRUE, ?)
            """;
        String color = "DONOR".equals(role) ? "#e11d48" : "#0ea5e9";

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int userId;
                try (PreparedStatement ps = conn.prepareStatement(insertUser, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, username);
                    ps.setString(2, email);
                    ps.setString(3, passwordHash);
                    ps.setString(4, fullName);
                    ps.setString(5, phone);
                    ps.setString(6, role);
                    ps.setString(7, color);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to retrieve user_id");
                        userId = keys.getInt(1);
                    }
                }

                if ("PATIENT".equals(role)) {
                    String insertPatient = """
                        INSERT INTO patients (user_id, date_of_birth, gender, blood_group, city)
                        VALUES (?, ?, ?, ?, ?)
                        """;
                    int patientId = 0;
                    try (PreparedStatement ps = conn.prepareStatement(insertPatient, Statement.RETURN_GENERATED_KEYS)) {
                        ps.setInt(1, userId);
                        if (dob != null && !dob.isBlank()) {
                            ps.setDate(2, java.sql.Date.valueOf(dob));
                        } else {
                            ps.setNull(2, Types.DATE);
                        }
                        ps.setString(3, (gender != null && !gender.isBlank()) ? gender : "Prefer not to say");
                        if (bloodGroup != null && !bloodGroup.isBlank()) {
                            ps.setString(4, bloodGroup);
                        } else {
                            ps.setNull(4, Types.VARCHAR);
                        }
                        ps.setString(5, city);
                        ps.executeUpdate();
                        try (ResultSet pk = ps.getGeneratedKeys()) {
                            if (pk.next()) patientId = pk.getInt(1);
                        }
                    }
                    if (patientId > 0) {
                        new IdentityDAO().generateUniqueMedicareIdInTx(conn, patientId, contactVerified ? "VERIFIED" : "PENDING");
                    }
                } else if ("DONOR".equals(role)) {
                    String insertDonor = """
                        INSERT INTO donors (user_id, blood_group, city, availability_status, consent_contact_sharing)
                        VALUES (?, ?, ?, 'AVAILABLE', FALSE)
                        """;
                    int donorId = 0;
                    try (PreparedStatement ps = conn.prepareStatement(insertDonor, Statement.RETURN_GENERATED_KEYS)) {
                        ps.setInt(1, userId);
                        ps.setString(2, bloodGroup);
                        ps.setString(3, city != null && !city.isBlank() ? city : "Bengaluru");
                        ps.executeUpdate();
                        try (ResultSet dk = ps.getGeneratedKeys()) {
                            if (dk.next()) donorId = dk.getInt(1);
                        }
                    }
                    if (donorId > 0) {
                        try (PreparedStatement pref = conn.prepareStatement(
                                "INSERT IGNORE INTO donor_preferences (donor_id, preferred_request_area) VALUES (?, ?)")) {
                            pref.setInt(1, donorId);
                            pref.setString(2, city != null && !city.isBlank() ? city : "Bengaluru");
                            pref.executeUpdate();
                        }
                    }
                }

                conn.commit();
                return userId;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public int createDoctorByAdmin(String username, String email, String passwordHash,
                                   String fullName, String phone, String specialization,
                                   String qualification, int experienceYears, double fee,
                                   String department, String bio, String wing) throws SQLException {
        String insertUser = """
            INSERT INTO users (username, email, password_hash, full_name, phone, role, is_active, avatar_color)
            VALUES (?, ?, ?, ?, ?, 'DOCTOR', TRUE, '#0284c7')
            """;
        String insertDoctor = """
            INSERT INTO doctors (user_id, specialization, qualification, experience_years, consultation_fee, department, bio, hospital_wing, is_available)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE)
            """;
        String insertAvail = """
            INSERT INTO doctor_availability (doctor_id, day_of_week, start_time, end_time, slot_duration_minutes, is_active)
            VALUES (?, ?, '09:00:00', '13:00:00', 30, TRUE)
            """;

        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int userId;
                try (PreparedStatement ps = conn.prepareStatement(insertUser, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, username);
                    ps.setString(2, email);
                    ps.setString(3, passwordHash);
                    ps.setString(4, fullName);
                    ps.setString(5, phone);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to create doctor user");
                        userId = keys.getInt(1);
                    }
                }

                int doctorId;
                try (PreparedStatement ps = conn.prepareStatement(insertDoctor, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, userId);
                    ps.setString(2, specialization);
                    ps.setString(3, qualification);
                    ps.setInt(4, experienceYears);
                    ps.setDouble(5, fee);
                    ps.setString(6, department);
                    ps.setString(7, bio);
                    ps.setString(8, wing != null && !wing.isBlank() ? wing : "Main Medical Tower");
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to create doctor profile");
                        doctorId = keys.getInt(1);
                    }
                }

                try (PreparedStatement ps = conn.prepareStatement(insertAvail)) {
                    for (int day = 1; day <= 5; day++) {
                        ps.setInt(1, doctorId);
                        ps.setInt(2, day);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                conn.commit();
                return userId;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public void updateLastLogin(int userId) throws SQLException {
        String sql = "UPDATE users SET last_login_at = CURRENT_TIMESTAMP WHERE user_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.executeUpdate();
        }
    }

    public void updateUserBasic(int userId, String fullName, String phone) throws SQLException {
        String sql = "UPDATE users SET full_name = ?, phone = ? WHERE user_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, fullName);
            ps.setString(2, phone);
            ps.setInt(3, userId);
            ps.executeUpdate();
        }
    }

    public void updatePassword(int userId, String passwordHash) throws SQLException {
        String sql = "UPDATE users SET password_hash = ? WHERE user_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, passwordHash);
            ps.setInt(2, userId);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listAllUsers() throws SQLException {
        String sql = """
            SELECT u.user_id, u.username, u.email, u.full_name, u.phone, u.role,
                   u.is_active, u.avatar_color, u.created_at, u.last_login_at
            FROM users u
            ORDER BY u.created_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("userId", rs.getInt("user_id"));
                m.put("username", rs.getString("username"));
                m.put("email", rs.getString("email"));
                m.put("fullName", rs.getString("full_name"));
                m.put("phone", rs.getString("phone"));
                m.put("role", rs.getString("role"));
                m.put("isActive", rs.getBoolean("is_active"));
                m.put("avatarColor", rs.getString("avatar_color"));
                m.put("createdAt", rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toString() : null);
                m.put("lastLoginAt", rs.getTimestamp("last_login_at") != null ? rs.getTimestamp("last_login_at").toString() : null);
                list.add(m);
            }
        }
        return list;
    }

    public boolean setUserActive(int userId, boolean active) throws SQLException {
        String sql = "UPDATE users SET is_active = ? WHERE user_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBoolean(1, active);
            ps.setInt(2, userId);
            return ps.executeUpdate() > 0;
        }
    }

    public String createPasswordResetCode(int userId) throws SQLException {
        String code = String.format("%06d", new java.security.SecureRandom().nextInt(1_000_000));
        String sql = """
            INSERT INTO password_resets (user_id, reset_code, expires_at, used)
            VALUES (?, ?, DATE_ADD(NOW(), INTERVAL 15 MINUTE), FALSE)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, code);
            ps.executeUpdate();
        }
        return code;
    }

    public Integer verifyAndConsumeResetCode(String identifier, String code) throws SQLException {
        String findSql = """
            SELECT pr.reset_id, u.user_id
            FROM password_resets pr
            JOIN users u ON pr.user_id = u.user_id
            WHERE (u.email = ? OR u.username = ?)
              AND pr.reset_code = ?
              AND pr.used = FALSE
              AND pr.expires_at > NOW()
            ORDER BY pr.created_at DESC
            LIMIT 1
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(findSql)) {
            ps.setString(1, identifier);
            ps.setString(2, identifier);
            ps.setString(3, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                int resetId = rs.getInt("reset_id");
                int userId = rs.getInt("user_id");
                try (PreparedStatement upd = conn.prepareStatement("UPDATE password_resets SET used = TRUE WHERE reset_id = ?")) {
                    upd.setInt(1, resetId);
                    upd.executeUpdate();
                }
                return userId;
            }
        }
    }

    private Map<String, Object> mapUserRow(ResultSet rs, boolean includeHash) throws SQLException {
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("userId", rs.getInt("user_id"));
        user.put("username", rs.getString("username"));
        user.put("email", rs.getString("email"));
        if (includeHash) {
            user.put("passwordHash", rs.getString("password_hash"));
        }
        user.put("fullName", rs.getString("full_name"));
        user.put("phone", rs.getString("phone"));
        user.put("role", rs.getString("role"));
        user.put("isActive", rs.getBoolean("is_active"));
        user.put("avatarColor", rs.getString("avatar_color"));
        user.put("createdAt", rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toString() : null);
        user.put("lastLoginAt", rs.getTimestamp("last_login_at") != null ? rs.getTimestamp("last_login_at").toString() : null);

        int patientId = rs.getInt("patient_id");
        if (!rs.wasNull()) {
            user.put("patientId", patientId);
            String mcId = rs.getString("medicare_id");
            user.put("medicareId", mcId);
            user.put("identityVerificationStatus", rs.getString("verification_status"));
        }
        String langCode = rs.getString("language_code");
        user.put("preferredLanguage", langCode != null ? langCode : "en");
        String themeMode = rs.getString("theme_mode");
        user.put("preferredTheme", themeMode != null ? themeMode : "LIGHT");
        int doctorId = rs.getInt("doctor_id");
        if (!rs.wasNull()) user.put("doctorId", doctorId);
        int donorId = rs.getInt("donor_id");
        if (!rs.wasNull()) user.put("donorId", donorId);
        return user;
    }
}
