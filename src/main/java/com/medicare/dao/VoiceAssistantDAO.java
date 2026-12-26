package com.medicare.dao;

import com.medicare.config.DBConfig;

import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Backend Intent Engine & Governance DAO for Feature One: Voice-Based Healthcare Assistant
 * and EmergencyConnect Directory.
 * Strict allowlist only — never evaluates dynamic SQL, JS, or OS commands from speech text.
 */
public class VoiceAssistantDAO {
    public static final Set<String> ALLOWLIST_INTENTS = Set.of(
            "VIEW_MEDICINES", "ADD_MEDICINE_REMINDER",
            "VIEW_APPOINTMENTS", "BOOK_APPOINTMENT", "VIEW_TOKENS", "CHECK_WAIT_TIME",
            "SEARCH_DONORS", "VIEW_BLOOD_REQUESTS",
            "VIEW_HEALTH_RECORDS", "VIEW_PRESCRIPTIONS",
            "FIND_HOSPITALS", "EMERGENCY_CONTACTS"
    );

    private static final ConcurrentHashMap<Integer, Deque<Long>> RATE_MAP = new ConcurrentHashMap<>();

    private void enforceRateLimit(int userId) {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        Deque<Long> q = RATE_MAP.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
            if (q.size() >= 40) {
                throw new IllegalStateException("Voice command rate limit exceeded. Wait a moment before retrying.");
            }
            q.addLast(now);
        }
    }

    public Map<String, Object> getUserPreferences(int userId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM voice_preferences WHERE user_id = ?")) {
                ps.setInt(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        out.put("voiceConsentAccepted", rs.getBoolean("voice_consent_accepted"));
                        out.put("preferredLanguage", rs.getString("preferred_language"));
                        out.put("privacyMode", rs.getBoolean("privacy_mode"));
                    } else {
                        out.put("voiceConsentAccepted", false);
                        out.put("preferredLanguage", "en");
                        out.put("privacyMode", true);
                    }
                }
            }
            Map<String, Object> adm = getAdminConfigInConn(conn);
            out.put("voiceEnabledGlobal", adm.get("voiceEnabled"));
            out.put("allowedIntents", adm.get("allowedIntents"));
        }
        return out;
    }

    public Map<String, Object> updateUserPreferences(int userId, boolean consentAccepted, String lang, boolean privacyMode) throws SQLException {
        String safeLang = Set.of("en", "ta", "hi", "te", "ml").contains(lang) ? lang : "en";
        String sql = """
            INSERT INTO voice_preferences (user_id, voice_consent_accepted, voice_consent_at, preferred_language, privacy_mode)
            VALUES (?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                voice_consent_accepted = VALUES(voice_consent_accepted),
                voice_consent_at = IF(VALUES(voice_consent_accepted) = TRUE, COALESCE(voice_consent_at, NOW()), NULL),
                preferred_language = VALUES(preferred_language),
                privacy_mode = VALUES(privacy_mode)
            """;
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setBoolean(2, consentAccepted);
            if (consentAccepted) ps.setTimestamp(3, Timestamp.valueOf(AppointmentDAO.nowIst())); else ps.setNull(3, Types.TIMESTAMP);
            ps.setString(4, safeLang);
            ps.setBoolean(5, privacyMode);
            ps.executeUpdate();
        }
        return getUserPreferences(userId);
    }

    public Map<String, Object> processCommand(int userId, String role, Integer patientId, Integer doctorId,
                                              String rawUtterance, String languageCode, boolean isSpeechSource) throws SQLException {
        enforceRateLimit(userId);
        if (rawUtterance == null || rawUtterance.isBlank()) {
            throw new IllegalArgumentException("Please speak or type a healthcare command.");
        }
        String text = rawUtterance.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        String safeLang = "en";

        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Object> admCfg = getAdminConfigInConn(conn);
            if (!Boolean.TRUE.equals(admCfg.get("voiceEnabled"))) {
                logVoiceEvent(conn, userId, role, "SYSTEM_DISABLED", safeLang, "REJECTED", "ADMIN_DISABLED");
                throw new IllegalStateException("Voice Healthcare Assistant is currently disabled by Administrator.");
            }
            if (isSpeechSource) {
                boolean consentOk = false;
                try (PreparedStatement cPs = conn.prepareStatement("SELECT voice_consent_accepted FROM voice_preferences WHERE user_id = ?")) {
                    cPs.setInt(1, userId);
                    try (ResultSet cRs = cPs.executeQuery()) {
                        if (cRs.next()) consentOk = cRs.getBoolean(1);
                    }
                }
                if (!consentOk) {
                    logVoiceEvent(conn, userId, role, "CONSENT_CHECK", safeLang, "REJECTED", "NO_CONSENT");
                    throw new SecurityException("Please accept voice processing & privacy consent before using microphone input.");
                }
            }

            boolean privacyMode = true;
            try (PreparedStatement pPs = conn.prepareStatement("SELECT privacy_mode FROM voice_preferences WHERE user_id = ?")) {
                pPs.setInt(1, userId);
                try (ResultSet pRs = pPs.executeQuery()) {
                    if (pRs.next()) privacyMode = pRs.getBoolean(1);
                }
            }

            String intent = classifyAllowlistedIntent(lower);
            @SuppressWarnings("unchecked")
            List<String> enabledIntents = (List<String>) admCfg.get("allowedIntents");

            if ("UNKNOWN".equals(intent) || !ALLOWLIST_INTENTS.contains(intent) || !enabledIntents.contains(intent)) {
                logVoiceEvent(conn, userId, role, "UNKNOWN".equals(intent) ? "UNKNOWN" : intent, safeLang, "UNKNOWN", "NOT_ALLOWLISTED");
                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("intent", "UNKNOWN");
                resp.put("actionStatus", "UNKNOWN");
                resp.put("speakAloud", false);
                resp.put("replyText", "Sorry, I only support safe MediCare commands (e.g., \"Show my medicines\", \"Book a doctor appointment\", \"Find O+ donors\", \"Show my health records\", or \"Find nearby hospitals\").");
                return resp;
            }

            // Never permit unauthorized roles to access patient-only modules via voice
            if (("VIEW_MEDICINES".equals(intent) || "ADD_MEDICINE_REMINDER".equals(intent) || "VIEW_HEALTH_RECORDS".equals(intent) || "VIEW_PRESCRIPTIONS".equals(intent)
                    || "BOOK_APPOINTMENT".equals(intent) || "VIEW_TOKENS".equals(intent) || "CHECK_WAIT_TIME".equals(intent))
                    && !"PATIENT".equals(role) && !("VIEW_APPOINTMENTS".equals(intent) && "DOCTOR".equals(role))) {
                logVoiceEvent(conn, userId, role, intent, safeLang, "REJECTED", "RBAC_FORBIDDEN");
                throw new SecurityException("Role " + role + " is not authorized to execute patient command " + intent + ".");
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("intent", intent);
            out.put("languageCode", safeLang);
            out.put("privacyMode", privacyMode);

            switch (intent) {
                case "FIND_HOSPITALS", "EMERGENCY_CONTACTS" -> {
                    // Immediate emergency response — zero unnecessary confirmation delay
                    Map<String, Object> emerg = getEmergencyDirectoryInConn(conn, patientId);
                    out.put("actionStatus", "EXECUTED");
                    out.put("navigateRoute", "emergency");
                    out.put("speakAloud", false);
                    out.put("data", emerg);
                    out.put("replyText", "Opening EmergencyConnect with nearby 24x7 trauma hospitals, ambulance helplines (108/102), and your registered emergency contacts.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "EXECUTED", null);
                }
                case "VIEW_MEDICINES" -> {
                    int pid = patientId != null ? patientId : 0;
                    List<Map<String, Object>> meds = new MedicineDAO().listMedicines(pid);
                    List<Map<String, Object>> today = new MedicineDAO().getDailyTimeline(pid, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")));
                    out.put("actionStatus", "EXECUTED");
                    out.put("navigateRoute", "meditrack");
                    out.put("speakAloud", !privacyMode);
                    out.put("data", Map.of("medicinesCount", meds.size(), "todayScheduleCount", today.size()));
                    out.put("replyText", "You have " + meds.size() + " saved medicine(s) and " + today.size() + " scheduled dose(s) today in MediTrack.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "EXECUTED", null);
                }
                case "ADD_MEDICINE_REMINDER" -> {
                    // Require explicit confirmation before saving to database; never prescribe medications independently
                    Map<String, String> extracted = extractMedicineDraft(text);
                    out.put("actionStatus", "CONFIRMATION_REQUIRED");
                    out.put("requiresConfirmation", true);
                    out.put("confirmActionType", "CREATE_MEDICINE_REMINDER");
                    out.put("navigateRoute", "meditrack");
                    out.put("speakAloud", false);
                    out.put("extracted", extracted);
                    out.put("replyText", "Prepared reminder draft for \"" + extracted.get("medicineName") + "\" at " + extracted.get("scheduledTime") + ". Please review and confirm before saving.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "CONFIRMATION_REQUIRED", null);
                }
                case "VIEW_APPOINTMENTS", "VIEW_TOKENS", "CHECK_WAIT_TIME" -> {
                    List<Map<String, Object>> appts = "DOCTOR".equals(role)
                            ? new AppointmentDAO().listForDoctor(doctorId)
                            : new AppointmentDAO().listForPatient(patientId);
                    Optional<Map<String, Object>> next = appts.stream()
                            .filter(a -> !List.of("CANCELLED", "COMPLETED", "NO_SHOW").contains(String.valueOf(a.get("status"))))
                            .findFirst();
                    out.put("actionStatus", "EXECUTED");
                    out.put("navigateRoute", "docslot");
                    out.put("navigateTab", "CHECK_WAIT_TIME".equals(intent) || "VIEW_TOKENS".equals(intent) ? "tracker" : "appointments");
                    out.put("speakAloud", !privacyMode);
                    if (next.isPresent()) {
                        Map<String, Object> a = next.get();
                        out.put("data", Map.of("appointmentCode", a.get("appointmentCode"), "tokenCode", a.get("tokenCode"),
                                "date", a.get("appointmentDate"), "timeSlot", a.get("timeSlot"), "status", a.get("status")));
                        out.put("replyText", "Next active appointment: " + a.get("appointmentCode") + " (" + a.get("tokenCode") + ") on " + a.get("appointmentDate") + " at " + a.get("timeSlot") + ".");
                    } else {
                        out.put("replyText", "You have no active upcoming appointments. Opening DocSlot.");
                    }
                    logVoiceEvent(conn, userId, role, intent, safeLang, "EXECUTED", null);
                }
                case "BOOK_APPOINTMENT" -> {
                    // Never execute paid appointment via voice; navigate & guide through standard DocSlot confirmation + ₹200 UPI flow
                    List<Map<String, Object>> docs = new DoctorDAO().searchDoctors(null, null, true, null);
                    out.put("actionStatus", "CONFIRMATION_REQUIRED");
                    out.put("requiresConfirmation", true);
                    out.put("confirmActionType", "START_DOCSLOT_BOOKING");
                    out.put("navigateRoute", "docslot");
                    out.put("navigateTab", "discover");
                    out.put("speakAloud", false);
                    out.put("data", Map.of("availableDoctors", docs.size()));
                    out.put("replyText", "Found " + docs.size() + " available doctor(s). Confirm to open DocSlot, select your slot, and complete verified payment.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "CONFIRMATION_REQUIRED", null);
                }
                case "SEARCH_DONORS" -> {
                    String bg = extractBloodGroup(text);
                    List<Map<String, Object>> matches = new DonorCalendarDAO().findEligibleMatches(bg, null, null, userId, role);
                    out.put("actionStatus", "EXECUTED");
                    out.put("navigateRoute", "bloodlink");
                    out.put("navigateTab", "matches");
                    out.put("speakAloud", false); // Never read donor identity/contact aloud
                    out.put("data", Map.of("bloodGroupFilter", bg != null ? bg : "ALL", "matchCount", matches.size()));
                    out.put("replyText", "Found " + matches.size() + " privacy-protected donor match(es)" + (bg != null ? " for " + bg : "") + ". Personal contacts stay hidden until donor consent.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "EXECUTED", null);
                }
                case "VIEW_BLOOD_REQUESTS" -> {
                    List<Map<String, Object>> reqs = new BloodRequestDAO().listRequests(null, null, false, null, null);
                    out.put("actionStatus", "EXECUTED");
                    out.put("navigateRoute", "bloodlink");
                    out.put("navigateTab", "requests");
                    out.put("speakAloud", false);
                    out.put("data", Map.of("requestCount", reqs.size()));
                    out.put("replyText", "Showing " + reqs.size() + " active & historical blood requests in BloodLink.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "EXECUTED", null);
                }
                case "VIEW_HEALTH_RECORDS", "VIEW_PRESCRIPTIONS" -> {
                    // Privacy mode: never read sensitive medical records or prescriptions aloud by default
                    int pid = patientId != null ? patientId : 0;
                    List<Map<String, Object>> recs = new MedicalRecordDAO().listForPatient(pid);
                    IdentityDAO.logAuditInTx(conn, pid, userId, role, "VOICE_HEALTHCARD_OPEN", "HEALTHCARD", pid, "ALLOWED",
                            "Opened HealthCard via authenticated Voice command (" + intent + "); audio speech suppressed.", null);
                    out.put("actionStatus", "EXECUTED");
                    out.put("navigateRoute", "healthcard");
                    out.put("speakAloud", false);
                    out.put("data", Map.of("recordCount", recs.size()));
                    out.put("replyText", "Opened your protected HealthCard (" + recs.size() + " record(s)). Spoken readout is suppressed in Privacy Mode.");
                    logVoiceEvent(conn, userId, role, intent, safeLang, "EXECUTED", null);
                }
            }
            return out;
        }
    }

    public Map<String, Object> getEmergencyDirectory(Integer patientId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            return getEmergencyDirectoryInConn(conn, patientId);
        }
    }

    private Map<String, Object> getEmergencyDirectoryInConn(Connection conn, Integer patientId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> hospitals = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM emergency_hospitals ORDER BY hospital_name ASC");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("hospitalId", rs.getInt("hospital_id"));
                h.put("hospitalName", rs.getString("hospital_name"));
                h.put("city", rs.getString("city"));
                h.put("emergencyPhone", rs.getString("emergency_phone"));
                h.put("ambulancePhone", rs.getString("ambulance_phone"));
                h.put("address", rs.getString("address"));
                h.put("hasTraumaCenter", rs.getBoolean("has_trauma_center"));
                h.put("hasBloodBank", rs.getBoolean("has_blood_bank"));
                h.put("is24x7", rs.getBoolean("is_24x7"));
                hospitals.add(h);
            }
        }
        out.put("hospitals", hospitals);
        out.put("helplines", List.of(
                Map.of("label", "National Emergency / Ambulance (India)", "number", "108"),
                Map.of("label", "Emergency Response Support", "number", "112"),
                Map.of("label", "Hospital Dispatch Helpline", "number", "102")
        ));
        if (patientId != null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT p.emergency_contact_name, p.emergency_contact_phone, pi.medicare_id, p.blood_group FROM patients p LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id WHERE p.patient_id = ?")) {
                ps.setInt(1, patientId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        Map<String, Object> ec = new LinkedHashMap<>();
                        ec.put("medicareId", rs.getString("medicare_id"));
                        ec.put("bloodGroup", rs.getString("blood_group"));
                        ec.put("contactName", rs.getString("emergency_contact_name"));
                        ec.put("contactPhone", rs.getString("emergency_contact_phone"));
                        out.put("patientEmergencyContact", ec);
                    }
                }
            }
        }
        return out;
    }

    public Map<String, Object> getAdminVoiceOverview() throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection conn = DBConfig.getConnection()) {
            out.put("config", getAdminConfigInConn(conn));
            Map<String, Integer> statusCounts = new LinkedHashMap<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT action_status, COUNT(*) FROM voice_command_logs GROUP BY action_status");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) statusCounts.put(rs.getString(1), rs.getInt(2));
            }
            out.put("statusStats", statusCounts);

            List<Map<String, Object>> recent = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT v.log_id, v.user_role, v.intent_code, v.language_code, v.action_status, v.error_code, v.created_at
                    FROM voice_command_logs v ORDER BY v.created_at DESC LIMIT 40
                    """); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("logId", rs.getInt("log_id"));
                    m.put("userRole", rs.getString("user_role"));
                    m.put("intentCode", rs.getString("intent_code"));
                    m.put("languageCode", rs.getString("language_code"));
                    m.put("actionStatus", rs.getString("action_status"));
                    m.put("errorCode", rs.getString("error_code"));
                    m.put("createdAt", rs.getTimestamp("created_at").toString());
                    recent.add(m);
                }
            }
            out.put("recentLogs", recent);
        }
        return out;
    }

    public Map<String, Object> updateAdminVoiceConfig(boolean enabled, String allowedCsv, int adminId) throws SQLException {
        List<String> valid = new ArrayList<>();
        if (allowedCsv != null && !allowedCsv.isBlank()) {
            for (String s : allowedCsv.split(",")) {
                String clean = s.trim().toUpperCase();
                if (ALLOWLIST_INTENTS.contains(clean)) valid.add(clean);
            }
        }
        if (valid.isEmpty()) valid.addAll(ALLOWLIST_INTENTS);
        String joined = String.join(",", valid);
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO voice_admin_config (config_id, voice_enabled, allowed_intents, updated_by_user_id) VALUES (1, ?, ?, ?) ON DUPLICATE KEY UPDATE voice_enabled = VALUES(voice_enabled), allowed_intents = VALUES(allowed_intents), updated_by_user_id = VALUES(updated_by_user_id)")) {
            ps.setBoolean(1, enabled);
            ps.setString(2, joined);
            ps.setInt(3, adminId);
            ps.executeUpdate();
            return getAdminConfigInConn(conn);
        }
    }

    private Map<String, Object> getAdminConfigInConn(Connection conn) throws SQLException {
        boolean enabled = true;
        List<String> intents = new ArrayList<>(ALLOWLIST_INTENTS);
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM voice_admin_config WHERE config_id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                enabled = rs.getBoolean("voice_enabled");
                String csv = rs.getString("allowed_intents");
                if (csv != null && !csv.isBlank()) {
                    intents = Arrays.stream(csv.split(",")).map(String::trim).filter(ALLOWLIST_INTENTS::contains).toList();
                }
            }
        }
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("voiceEnabled", enabled);
        cfg.put("allowedIntents", intents);
        return cfg;
    }

    private void logVoiceEvent(Connection conn, int userId, String role, String intent, String lang, String status, String err) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO voice_command_logs (user_id, user_role, intent_code, language_code, action_status, error_code) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, userId);
            ps.setString(2, role);
            ps.setString(3, intent);
            ps.setString(4, lang);
            ps.setString(5, status);
            ps.setString(6, err);
            ps.executeUpdate();
        }
    }

    private String classifyAllowlistedIntent(String lower) {
        if (lower.contains("hospital") || lower.contains("emergency") || lower.contains("ambulance") || lower.contains("அவசர") || lower.contains("आपात")) {
            return lower.contains("contact") ? "EMERGENCY_CONTACTS" : "FIND_HOSPITALS";
        }
        if (lower.contains("add") && (lower.contains("medicine") || lower.contains("reminder") || lower.contains("pill"))) {
            return "ADD_MEDICINE_REMINDER";
        }
        if (lower.contains("medicine") || lower.contains("pill") || lower.contains("dose") || lower.contains("மருந்து") || lower.contains("दवा")) {
            return "VIEW_MEDICINES";
        }
        if (lower.contains("wait") && (lower.contains("time") || lower.contains("queue"))) {
            return "CHECK_WAIT_TIME";
        }
        if (lower.contains("token")) {
            return "VIEW_TOKENS";
        }
        if ((lower.contains("book") || lower.contains("schedule")) && (lower.contains("doctor") || lower.contains("appointment"))) {
            return "BOOK_APPOINTMENT";
        }
        if (lower.contains("appointment") || lower.contains("doctor") || lower.contains("நியமனம்") || lower.contains("डॉक्टर")) {
            return lower.contains("available") ? "BOOK_APPOINTMENT" : "VIEW_APPOINTMENTS";
        }
        if (lower.contains("blood request") || lower.contains("my requests")) {
            return "VIEW_BLOOD_REQUESTS";
        }
        if (lower.contains("donor") || lower.contains("blood") || lower.contains("இரத்த") || lower.contains("रक्त")) {
            return "SEARCH_DONORS";
        }
        if (lower.contains("prescription")) {
            return "VIEW_PRESCRIPTIONS";
        }
        if (lower.contains("health record") || lower.contains("medical history") || lower.contains("healthcard") || lower.contains("medical record")) {
            return "VIEW_HEALTH_RECORDS";
        }
        return "UNKNOWN";
    }

    private Map<String, String> extractMedicineDraft(String text) {
        String medName = "Medication Reminder";
        Matcher mName = Pattern.compile("(?i)(?:for|add(?: a)? medicine reminder(?: for)?)\\s+([A-Za-z0-9\\s-]{2,40}?)(?:\\s+(?:at|daily|every|once|twice)|$)").matcher(text);
        if (mName.find()) {
            medName = mName.group(1).trim();
        }
        String timeStr = "09:00";
        Matcher mTime = Pattern.compile("\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\b", Pattern.CASE_INSENSITIVE).matcher(text);
        if (mTime.find()) {
            int hr = Integer.parseInt(mTime.group(1));
            int min = mTime.group(2) != null ? Integer.parseInt(mTime.group(2)) : 0;
            String ampm = mTime.group(3);
            if (ampm != null && ampm.equalsIgnoreCase("pm") && hr < 12) hr += 12;
            if (ampm != null && ampm.equalsIgnoreCase("am") && hr == 12) hr = 0;
            if (hr >= 0 && hr <= 23 && min >= 0 && min <= 59) {
                timeStr = String.format("%02d:%02d", hr, min);
            }
        }
        Map<String, String> draft = new LinkedHashMap<>();
        draft.put("medicineName", medName);
        draft.put("scheduledTime", timeStr);
        draft.put("dosage", "1 tablet");
        draft.put("frequency", "Once Daily");
        return draft;
    }

    private String extractBloodGroup(String text) {
        String upper = text.toUpperCase(Locale.ROOT)
                .replace("POSITIVE", "+").replace("NEGATIVE", "-")
                .replace("VE", "");
        Matcher m = Pattern.compile("\\b(AB|A|B|O)\\s*([+-])").matcher(upper);
        if (m.find()) {
            return m.group(1) + m.group(2);
        }
        return null;
    }
}

