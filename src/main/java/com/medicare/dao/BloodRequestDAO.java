package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/**
 * JDBC DAO for BloodLink: Blood requests, emergency tracking, and consent-aware donor responses.
 */
public class BloodRequestDAO {

    public int createRequest(int requesterUserId, String patientName, String bloodGroupNeeded,
                             int unitsNeeded, String hospitalName, String city, String contactPhone,
                             String urgencyLevel, boolean isEmergency, LocalDate neededByDate,
                             String notes) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Duplicate blood request guard for same requester, blood group, hospital, and date
                String dupSql = """
                    SELECT request_id FROM blood_requests
                    WHERE requester_user_id = ? AND blood_group_needed = ? AND hospital_name = ? AND needed_by_date = ?
                      AND status IN ('PENDING','NOTIFIED','ACCEPTED','CONTACT_ALLOWED')
                    LIMIT 1 FOR UPDATE
                    """;
                try (PreparedStatement dPs = conn.prepareStatement(dupSql)) {
                    dPs.setInt(1, requesterUserId);
                    dPs.setString(2, bloodGroupNeeded);
                    dPs.setString(3, hospitalName);
                    dPs.setDate(4, java.sql.Date.valueOf(neededByDate));
                    try (ResultSet dRs = dPs.executeQuery()) {
                        if (dRs.next()) {
                            throw new IllegalStateException("Duplicate blood request blocked: an active request already exists for this hospital and date.");
                        }
                    }
                }

                String sql = """
                    INSERT INTO blood_requests
                        (requester_user_id, patient_name, blood_group_needed, units_needed, hospital_name,
                         city, contact_phone, urgency_level, is_emergency, needed_by_date, notes, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')
                    """;
                int requestId;
                try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, requesterUserId);
                    ps.setString(2, patientName);
                    ps.setString(3, bloodGroupNeeded);
                    ps.setInt(4, unitsNeeded);
                    ps.setString(5, hospitalName);
                    ps.setString(6, city);
                    ps.setString(7, contactPhone);
                    ps.setString(8, urgencyLevel);
                    ps.setBoolean(9, isEmergency);
                    ps.setDate(10, java.sql.Date.valueOf(neededByDate));
                    ps.setString(11, notes);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new SQLException("Failed to create blood request");
                        requestId = keys.getInt(1);
                    }
                }

                // Notify compatible, frequency-capped donors via DonorCalendarDAO without duplicate notification spam
                new DonorCalendarDAO().notifyEligibleDonorsInTx(conn, requestId, bloodGroupNeeded, city, isEmergency, hospitalName, requesterUserId);
                conn.commit();
                return requestId;
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof SQLException se) throw se;
                if (e instanceof RuntimeException re) throw re;
                throw new SQLException(e);
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<Map<String, Object>> listRequests(String bloodGroup, String city,
                                                  boolean emergencyOnly, String status,
                                                  Integer currentDonorId) throws SQLException {
        StringBuilder sb = new StringBuilder("""
            SELECT br.*, u.full_name AS requester_name,
                   (SELECT COUNT(*) FROM donor_responses dr WHERE dr.request_id = br.request_id AND dr.response_status IN ('INTERESTED','ACCEPTED','COMPLETED')) AS response_count
            """);
        if (currentDonorId != null) {
            sb.append(", (SELECT dr2.response_status FROM donor_responses dr2 WHERE dr2.request_id = br.request_id AND dr2.donor_id = ?) AS my_response_status ");
        } else {
            sb.append(", NULL AS my_response_status ");
        }
        sb.append("""
            FROM blood_requests br
            JOIN users u ON br.requester_user_id = u.user_id
            WHERE 1=1
            """);

        List<Object> params = new ArrayList<>();
        if (currentDonorId != null) params.add(currentDonorId);

        if (bloodGroup != null && !bloodGroup.isBlank() && !"ALL".equalsIgnoreCase(bloodGroup)) {
            sb.append(" AND br.blood_group_needed = ? ");
            params.add(bloodGroup.trim().toUpperCase());
        }
        if (city != null && !city.isBlank()) {
            sb.append(" AND br.city LIKE ? ");
            params.add("%" + city.trim() + "%");
        }
        if (emergencyOnly) {
            sb.append(" AND br.is_emergency = TRUE ");
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            sb.append(" AND br.status = ? ");
            params.add(status.trim().toUpperCase());
        }
        sb.append(" ORDER BY br.is_emergency DESC, (br.status = 'PENDING') DESC, br.created_at DESC ");

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sb.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("requestId", rs.getInt("request_id"));
                    m.put("requesterUserId", rs.getInt("requester_user_id"));
                    m.put("requesterName", rs.getString("requester_name"));
                    m.put("patientName", rs.getString("patient_name"));
                    m.put("bloodGroupNeeded", rs.getString("blood_group_needed"));
                    m.put("unitsNeeded", rs.getInt("units_needed"));
                    m.put("hospitalName", rs.getString("hospital_name"));
                    m.put("city", rs.getString("city"));
                    m.put("contactPhone", rs.getString("contact_phone"));
                    m.put("urgencyLevel", rs.getString("urgency_level"));
                    m.put("isEmergency", rs.getBoolean("is_emergency"));
                    m.put("neededByDate", rs.getDate("needed_by_date").toString());
                    m.put("notes", rs.getString("notes"));
                    m.put("status", rs.getString("status"));
                    m.put("responseCount", rs.getInt("response_count"));
                    m.put("myResponseStatus", rs.getString("my_response_status"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }

    public void respondToRequest(int requestId, int donorId, String donorName,
                                 String responseStatus, boolean consentShared, String message) throws SQLException {
        String checkReqSql = "SELECT requester_user_id, blood_group_needed, patient_name, status FROM blood_requests WHERE request_id = ?";
        try (Connection conn = DBConfig.getConnection()) {
            int requesterUserId;
            String bg;
            String patName;
            try (PreparedStatement ps = conn.prepareStatement(checkReqSql)) {
                ps.setInt(1, requestId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Blood request not found");
                    requesterUserId = rs.getInt("requester_user_id");
                    bg = rs.getString("blood_group_needed");
                    patName = rs.getString("patient_name");
                }
            }

            String upsertSql = """
                INSERT INTO donor_responses (request_id, donor_id, response_status, consent_shared, message)
                VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    response_status = VALUES(response_status),
                    consent_shared = VALUES(consent_shared),
                    message = VALUES(message),
                    responded_at = CURRENT_TIMESTAMP
                """;
            try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
                ps.setInt(1, requestId);
                ps.setInt(2, donorId);
                ps.setString(3, responseStatus);
                ps.setBoolean(4, consentShared);
                ps.setString(5, message);
                ps.executeUpdate();
            }

            if ("COMPLETED".equals(responseStatus)) {
                String updDonor = "UPDATE donors SET total_donations = total_donations + 1, last_donation_date = CURDATE(), availability_status = 'RECENTLY_DONATED' WHERE donor_id = ?";
                try (PreparedStatement ps = conn.prepareStatement(updDonor)) {
                    ps.setInt(1, donorId);
                    ps.executeUpdate();
                }
            }

            String consentTxt = consentShared ? "Contact sharing consented." : "Contact kept private.";
            new NotificationDAO().create(requesterUserId, "DONOR_RESPONSE",
                    "Donor Response (" + bg + "): " + responseStatus,
                    donorName + " responded '" + responseStatus + "' for " + patName + "'s request. " + consentTxt,
                    "bloodlink");
        }
    }

    public List<Map<String, Object>> listResponsesForRequest(int requestId, int viewerUserId, String viewerRole) throws SQLException {
        String reqOwnerSql = "SELECT requester_user_id FROM blood_requests WHERE request_id = ?";
        int ownerId = -1;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(reqOwnerSql)) {
            ps.setInt(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) ownerId = rs.getInt("requester_user_id");
            }
        }
        boolean canSeePrivate = "ADMIN".equals(viewerRole) || viewerUserId == ownerId;

        String sql = """
            SELECT dr.*, dn.blood_group, dn.city, dn.availability_status, dn.consent_contact_sharing,
                   u.full_name, u.phone, u.email
            FROM donor_responses dr
            JOIN donors dn ON dr.donor_id = dn.donor_id
            JOIN users u ON dn.user_id = u.user_id
            WHERE dr.request_id = ?
            ORDER BY dr.responded_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    boolean consent = rs.getBoolean("consent_shared") || rs.getBoolean("consent_contact_sharing");
                    m.put("responseId", rs.getInt("response_id"));
                    m.put("requestId", rs.getInt("request_id"));
                    m.put("donorId", rs.getInt("donor_id"));
                    m.put("donorName", rs.getString("full_name"));
                    m.put("bloodGroup", rs.getString("blood_group"));
                    m.put("city", rs.getString("city"));
                    m.put("responseStatus", rs.getString("response_status"));
                    m.put("consentShared", consent);
                    m.put("message", rs.getString("message"));
                    m.put("respondedAt", rs.getTimestamp("responded_at").toString());
                    if (consent && canSeePrivate) {
                        m.put("phone", rs.getString("phone"));
                        m.put("email", rs.getString("email"));
                    } else {
                        m.put("phone", "Protected until donor consents");
                        m.put("email", "Protected");
                    }
                    list.add(m);
                }
            }
        }
        return list;
    }

    public boolean updateRequestStatus(int requestId, String status, int actorUserId, String actorRole) throws SQLException {
        String checkSql = "SELECT requester_user_id FROM blood_requests WHERE request_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(checkSql)) {
            ps.setInt(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                int ownerId = rs.getInt("requester_user_id");
                if (!"ADMIN".equals(actorRole) && ownerId != actorUserId) {
                    throw new SecurityException("Only the requester or Admin can update this blood request status.");
                }
            }
        }
        String upd = "UPDATE blood_requests SET status = ? WHERE request_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(upd)) {
            ps.setString(1, status);
            ps.setInt(2, requestId);
            return ps.executeUpdate() > 0;
        }
    }

    public List<Map<String, Object>> getDonorContributionHistory(int donorId) throws SQLException {
        String sql = """
            SELECT dr.response_id, dr.response_status, dr.consent_shared, dr.message, dr.responded_at,
                   br.request_id, br.patient_name, br.blood_group_needed, br.units_needed,
                   br.hospital_name, br.city, br.urgency_level, br.is_emergency, br.status AS request_status
            FROM donor_responses dr
            JOIN blood_requests br ON dr.request_id = br.request_id
            WHERE dr.donor_id = ?
            ORDER BY dr.responded_at DESC
            """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, donorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("responseId", rs.getInt("response_id"));
                    m.put("requestId", rs.getInt("request_id"));
                    m.put("patientName", rs.getString("patient_name"));
                    m.put("bloodGroupNeeded", rs.getString("blood_group_needed"));
                    m.put("unitsNeeded", rs.getInt("units_needed"));
                    m.put("hospitalName", rs.getString("hospital_name"));
                    m.put("city", rs.getString("city"));
                    m.put("urgencyLevel", rs.getString("urgency_level"));
                    m.put("isEmergency", rs.getBoolean("is_emergency"));
                    m.put("responseStatus", rs.getString("response_status"));
                    m.put("requestStatus", rs.getString("request_status"));
                    m.put("consentShared", rs.getBoolean("consent_shared"));
                    m.put("message", rs.getString("message"));
                    m.put("respondedAt", rs.getTimestamp("responded_at").toString());
                    list.add(m);
                }
            }
        }
        return list;
    }
}
