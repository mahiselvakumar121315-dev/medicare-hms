package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/**
 * JDBC DAO for Role-Based Dashboards (real live MySQL metrics & chart datasets).
 */
public class DashboardDAO {

    public Map<String, Object> getAdminOverview() throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            out.put("totalPatients", count(conn, "SELECT COUNT(*) FROM patients"));
            out.put("totalDoctors", count(conn, "SELECT COUNT(*) FROM doctors"));
            out.put("totalDonors", count(conn, "SELECT COUNT(*) FROM donors"));
            out.put("totalAppointments", count(conn, "SELECT COUNT(*) FROM appointments"));
            out.put("activeBloodRequests", count(conn, "SELECT COUNT(*) FROM blood_requests WHERE status IN ('PENDING','ACCEPTED')"));
            out.put("emergencyBloodRequests", count(conn, "SELECT COUNT(*) FROM blood_requests WHERE is_emergency = TRUE AND status = 'PENDING'"));
            out.put("totalMedicalRecords", count(conn, "SELECT COUNT(*) FROM medical_records"));

            // Appointment status breakdown
            List<Map<String, Object>> apptStats = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT status, COUNT(*) AS cnt FROM appointments GROUP BY status");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    apptStats.add(Map.of("label", rs.getString("status"), "value", rs.getInt("cnt")));
                }
            }
            out.put("appointmentStatusBreakdown", apptStats);

            // Appointment activity by date (last 7 days + next 7 days)
            List<Map<String, Object>> apptTimeline = new ArrayList<>();
            String timelineSql = """
                SELECT appointment_date, COUNT(*) AS cnt
                FROM appointments
                WHERE appointment_date BETWEEN DATE_SUB(CURDATE(), INTERVAL 14 DAY) AND DATE_ADD(CURDATE(), INTERVAL 14 DAY)
                GROUP BY appointment_date
                ORDER BY appointment_date ASC
                """;
            try (PreparedStatement ps = conn.prepareStatement(timelineSql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    apptTimeline.add(Map.of(
                            "date", rs.getDate("appointment_date").toString(),
                            "count", rs.getInt("cnt")
                    ));
                }
            }
            out.put("appointmentActivity", apptTimeline);

            // Blood group donor supply vs request demand
            List<Map<String, Object>> bloodStats = new ArrayList<>();
            String bloodSql = """
                SELECT bg.blood_group,
                       COALESCE(d.cnt, 0) AS donors,
                       COALESCE(r.cnt, 0) AS requests
                FROM (
                    SELECT 'O+' AS blood_group UNION SELECT 'O-' UNION SELECT 'A+' UNION SELECT 'A-'
                    UNION SELECT 'B+' UNION SELECT 'B-' UNION SELECT 'AB+' UNION SELECT 'AB-'
                ) bg
                LEFT JOIN (SELECT blood_group, COUNT(*) AS cnt FROM donors GROUP BY blood_group) d ON bg.blood_group = d.blood_group
                LEFT JOIN (SELECT blood_group_needed, COUNT(*) AS cnt FROM blood_requests WHERE status IN ('PENDING','ACCEPTED') GROUP BY blood_group_needed) r ON bg.blood_group = r.blood_group_needed
                """;
            try (PreparedStatement ps = conn.prepareStatement(bloodSql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("bloodGroup", rs.getString("blood_group"));
                    m.put("donors", rs.getInt("donors"));
                    m.put("requests", rs.getInt("requests"));
                    bloodStats.add(m);
                }
            }
            out.put("bloodStats", bloodStats);

            // Recent registrations
            List<Map<String, Object>> recent = new ArrayList<>();
            String recentSql = """
                SELECT user_id, username, full_name, email, role, avatar_color, created_at
                FROM users
                ORDER BY created_at DESC
                LIMIT 6
                """;
            try (PreparedStatement ps = conn.prepareStatement(recentSql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("userId", rs.getInt("user_id"));
                    m.put("username", rs.getString("username"));
                    m.put("fullName", rs.getString("full_name"));
                    m.put("email", rs.getString("email"));
                    m.put("role", rs.getString("role"));
                    m.put("avatarColor", rs.getString("avatar_color"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    recent.add(m);
                }
            }
            out.put("recentRegistrations", recent);
        }
        return out;
    }

    public Map<String, Object> getPatientOverview(int patientId, int userId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        PatientDAO patientDAO = new PatientDAO();
        MedicineDAO medicineDAO = new MedicineDAO();
        AppointmentDAO appointmentDAO = new AppointmentDAO();
        MedicalRecordDAO recordDAO = new MedicalRecordDAO();
        NotificationDAO notifDAO = new NotificationDAO();

        out.put("patient", patientDAO.findByPatientId(patientId));
        out.put("todayMedicines", medicineDAO.getDailyTimeline(patientId, LocalDate.now()));
        out.put("adherence", medicineDAO.getAdherenceReport(patientId, 7));

        List<Map<String, Object>> allAppts = appointmentDAO.listForPatient(patientId);
        List<Map<String, Object>> upcoming = allAppts.stream()
                .filter(a -> !"CANCELLED".equals(a.get("status")) && !"COMPLETED".equals(a.get("status")) && !"NO_SHOW".equals(a.get("status")))
                .limit(5)
                .toList();
        out.put("upcomingAppointments", upcoming);
        out.put("cancelledAppointmentsCount", allAppts.stream().filter(a -> "CANCELLED".equals(a.get("status"))).count());
        out.put("totalAppointments", allAppts.size());
        out.put("availableCredits", appointmentDAO.listCreditsForPatient(patientId).stream()
                .filter(c -> "AVAILABLE".equals(c.get("creditStatus"))).toList());
        out.put("delayCompensations", new SmartQueueDAO().listCompensationsForPatient(patientId).stream()
                .filter(dc -> "ISSUED".equals(dc.get("status"))).toList());
        out.put("activeWaitlist", appointmentDAO.listWaitingListForPatient(patientId).stream()
                .filter(w -> "WAITING".equals(w.get("offerStatus")) || "OFFERED".equals(w.get("offerStatus"))).toList());
        out.put("recentRecords", recordDAO.listForPatient(patientId).stream().limit(4).toList());
        out.put("notifications", notifDAO.listForUser(userId, 5));
        out.put("unreadNotifications", notifDAO.countUnread(userId));
        return out;
    }

    public Map<String, Object> getDoctorOverview(int doctorId, int userId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        DoctorDAO doctorDAO = new DoctorDAO();
        AppointmentDAO apptDAO = new AppointmentDAO();
        MedicalRecordDAO recordDAO = new MedicalRecordDAO();
        NotificationDAO notifDAO = new NotificationDAO();

        out.put("doctor", doctorDAO.findByDoctorId(doctorId));
        out.put("availability", doctorDAO.getAvailability(doctorId));

        List<Map<String, Object>> allAppts = apptDAO.listForDoctor(doctorId);
        String today = LocalDate.now().toString();
        List<Map<String, Object>> todayAppts = allAppts.stream()
                .filter(a -> today.equals(a.get("appointmentDate")) && !"CANCELLED".equals(a.get("status")))
                .toList();
        List<Map<String, Object>> upcomingAppts = allAppts.stream()
                .filter(a -> ((String) a.get("appointmentDate")).compareTo(today) >= 0 && !"CANCELLED".equals(a.get("status")) && !"COMPLETED".equals(a.get("status")))
                .toList();

        out.put("todayAppointments", todayAppts);
        out.put("upcomingAppointments", upcomingAppts);
        out.put("totalAppointments", allAppts.size());
        out.put("completedAppointments", allAppts.stream().filter(a -> "COMPLETED".equals(a.get("status"))).count());
        out.put("pendingAppointments", allAppts.stream().filter(a -> "PENDING".equals(a.get("status"))).count());
        out.put("authorizedPatients", recordDAO.listAuthorizedPatientsForDoctor(doctorId));
        out.put("notifications", notifDAO.listForUser(userId, 5));
        return out;
    }

    public Map<String, Object> getDonorOverview(int donorId, int userId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        DonorDAO donorDAO = new DonorDAO();
        BloodRequestDAO bloodDAO = new BloodRequestDAO();
        NotificationDAO notifDAO = new NotificationDAO();

        Map<String, Object> donor = donorDAO.findByUserId(userId);
        out.put("donor", donor);
        List<Map<String, Object>> allRequests = bloodDAO.listRequests(null, null, false, "PENDING", donorId);
        List<Map<String, Object>> emergencyRequests = allRequests.stream()
                .filter(r -> Boolean.TRUE.equals(r.get("isEmergency")))
                .toList();

        out.put("openRequests", allRequests);
        out.put("emergencyRequests", emergencyRequests);
        out.put("contributionHistory", bloodDAO.getDonorContributionHistory(donorId));
        out.put("notifications", notifDAO.listForUser(userId, 5));
        return out;
    }

    private int count(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }
}
