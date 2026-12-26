package com.medicare.dao;

import com.medicare.config.DBConfig;
import com.medicare.service.AiChatbotService;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JDBC DAO for Feature One (v6): AI Medical Assistant Chatbot.
 * Strict user-scoped conversation storage, rate limiting, consent tracking,
 * emergency detection (112/108), and minimal authorized personal app retrieval.
 */
public class AiChatbotDAO {
    private static final ConcurrentHashMap<Integer, Deque<Long>> CHAT_RATE = new ConcurrentHashMap<>();
    private final AiChatbotService aiService = new AiChatbotService();

    private void checkRateLimit(int userId) {
        long now = System.currentTimeMillis();
        long cutoff = now - 60_000L;
        Deque<Long> q = CHAT_RATE.computeIfAbsent(userId, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) q.pollFirst();
            if (q.size() >= 15) {
                throw new IllegalStateException("Chatbot rate limit reached. Please wait a minute before sending more messages.");
            }
            q.addLast(now);
        }
    }

    public Map<String, Object> getSessionAndHistory(int userId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Object> sess = ensureSession(conn, userId);
            int sessionId = (Integer) sess.get("sessionId");
            List<Map<String, Object>> messages = new ArrayList<>();
            String sql = """
                SELECT message_id, sender, message_text, intent_code, language_code, provider_used, is_emergency, created_at
                FROM ai_chat_messages
                WHERE session_id = ?
                ORDER BY message_id DESC
                LIMIT 30
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, sessionId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("messageId", rs.getInt("message_id"));
                        m.put("sender", rs.getString("sender"));
                        m.put("text", rs.getString("message_text"));
                        m.put("intentCode", rs.getString("intent_code"));
                        m.put("languageCode", rs.getString("language_code"));
                        m.put("providerUsed", rs.getString("provider_used"));
                        m.put("isEmergency", rs.getBoolean("is_emergency"));
                        m.put("createdAt", rs.getTimestamp("created_at").toString());
                        messages.add(m);
                    }
                }
            }
            Collections.reverse(messages);
            sess.put("messages", messages);
            sess.put("externalAiConfigured", aiService.isExternalProviderConfigured());
            sess.put("providerMode", aiService.getConfiguredMode());
            return sess;
        }
    }

    public void updateConsentAndLanguage(int userId, boolean consentAccepted, String languageCode) throws SQLException {
        String safeLang = "en";
        try (Connection conn = DBConfig.getConnection()) {
            ensureSession(conn, userId);
            String sql = """
                UPDATE ai_chat_sessions
                SET ai_consent_accepted = ?,
                    ai_consent_at = CASE WHEN ? THEN COALESCE(ai_consent_at, CURRENT_TIMESTAMP) ELSE NULL END,
                    preferred_language = ?
                WHERE user_id = ?
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setBoolean(1, consentAccepted);
                ps.setBoolean(2, consentAccepted);
                ps.setString(3, safeLang);
                ps.setInt(4, userId);
                ps.executeUpdate();
            }
        }
    }

    public void clearHistory(int userId) throws SQLException {
        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Object> sess = ensureSession(conn, userId);
            int sessionId = (Integer) sess.get("sessionId");
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM ai_chat_messages WHERE session_id = ?")) {
                ps.setInt(1, sessionId);
                ps.executeUpdate();
            }
            auditChat(conn, userId, "USER", "CLEAR_CHAT", "SYSTEM", null, "User cleared AI chat conversation history.");
        }
    }

    public Map<String, Object> handleMessage(int userId, String role, Integer patientId,
                                             Integer doctorId, Integer donorId,
                                             String messageText, String languageCode) throws SQLException {
        checkRateLimit(userId);
        String cleanMsg = messageText == null ? "" : messageText.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").trim();
        if (cleanMsg.isEmpty()) throw new IllegalArgumentException("Please enter a question for the assistant.");
        if (cleanMsg.length() > 1000) throw new IllegalArgumentException("Message cannot exceed 1000 characters.");

        String safeLang = "en";
        String low = cleanMsg.toLowerCase();

        try (Connection conn = DBConfig.getConnection()) {
            Map<String, Object> sess = ensureSession(conn, userId);
            int sessionId = (Integer) sess.get("sessionId");
            boolean consent = Boolean.TRUE.equals(sess.get("aiConsentAccepted"));

            saveMessage(conn, sessionId, "USER", cleanMsg, null, safeLang, "USER_INPUT", false);

            // 1. Emergency Fast-Path FIRST (No delay, no diagnosis, immediate 112/108 + EmergencyConnect)
            if (isEmergencyQuery(low)) {
                String emText = "ta".equals(safeLang)
                        ? "அவசர மருத்துவ அறிகுறி இருந்தால் உடனடியாக அருகிலுள்ள அவசர சிகிச்சைப் பிரிவிற்குச் செல்லவும் அல்லது இந்திய தேசிய அவசர எண் 112 / ஆம்புலன்ஸ் 108 ஐ அழைக்கவும். கீழே உள்ள EmergencyConnect மூலம் அருகிலுள்ள மருத்துவமனைகள் மற்றும் Google Maps வழியைத் திறக்கவும்."
                        : "If you or someone nearby may be having a medical emergency, seek urgent medical care immediately or call India National Emergency 112 / Ambulance 108. Do not wait for chat responses — open EmergencyConnect below for nearby 24x7 hospitals and GPS Google Maps directions.";
                saveMessage(conn, sessionId, "ASSISTANT", emText, "EMERGENCY_ALERT", safeLang, "EMERGENCY_GUARD", true);
                auditChat(conn, userId, role, "EMERGENCY_ALERT", "EMERGENCY_GUARD", "URGENT_112_108", "Emergency helpline & EmergencyConnect surfaced immediately.");
                return buildResponse(emText, "EMERGENCY_ALERT", "EMERGENCY_GUARD", safeLang, true, "emergency", null, false,
                        List.of("112", "108"));
            }

            // 2. Medication prescribing / Clinical diagnosis safety refusal
            if (isUnsafeClinicalAction(low)) {
                String refText = "ta".equals(safeLang)
                        ? "பாதுகாப்புக் காரணங்களுக்காக, நான் மருந்துகளைப் பரிந்துரைக்கவோ, மருந்து அளவைத் தீர்மானிக்கவோ, அல்லது ஆய்வக அறிக்கைகளைக் கொண்டு நோய் கண்டறியவோ முடியாது. தயவுசெய்து தகுதிவாய்ந்த மருத்துவரை DocSlot மூலம் சந்திக்கவும்."
                        : "For your safety, I cannot prescribe medications, decide dosages, modify a doctor's prescription, or diagnose diseases from symptoms or reports. Please consult a qualified doctor via DocSlot or speak with a licensed pharmacist.";
                saveMessage(conn, sessionId, "ASSISTANT", refText, "CLINICAL_SAFETY_GUARD", safeLang, "SAFETY_GUARD", false);
                auditChat(conn, userId, role, "CLINICAL_SAFETY_GUARD", "SAFETY_GUARD", "REFUSED_RX_OR_DX", "Directed user to licensed clinician.");
                return buildResponse(refText, "CLINICAL_SAFETY_GUARD", "SAFETY_GUARD", safeLang, false, "docslot", null, false, null);
            }

            // 3. Authorized minimal application queries (server-side ownership strictly verified)
            if (isPersonalAppointmentQuery(low)) {
                String ans;
                if ("PATIENT".equals(role) && patientId != null) {
                    List<Map<String, Object>> appts = new AppointmentDAO().listForPatient(patientId);
                    Optional<Map<String, Object>> active = appts.stream()
                            .filter(a -> !List.of("CANCELLED", "COMPLETED", "NO_SHOW").contains(String.valueOf(a.get("status"))))
                            .findFirst();
                    if (active.isPresent()) {
                        Map<String, Object> a = active.get();
                        ans = "ta".equals(safeLang)
                                ? "உங்கள் அடுத்த மருத்துவ சந்திப்பு: " + a.get("appointmentCode") + " (டோக்கன்: " + a.get("tokenCode") + "), தேதி " + a.get("appointmentDate") + " நேரம் " + a.get("timeSlot") + ", நிலை: " + a.get("status") + "."
                                : "Your next appointment is " + a.get("appointmentCode") + " (Token: " + a.get("tokenCode") + ") with " + a.get("doctorName") + " on " + a.get("appointmentDate") + " at " + a.get("timeSlot") + " (Status: " + a.get("status") + ").";
                    } else {
                        ans = "ta".equals(safeLang)
                                ? "உங்களுக்கு தற்போது வரவிருக்கும் மருத்துவ சந்திப்புகள் இல்லை. DocSlot வழியாக புதிய சந்திப்பைப் பதிவு செய்யலாம்."
                                : "You have no active upcoming appointments right now. You can book a doctor consultation in DocSlot.";
                    }
                } else if ("DOCTOR".equals(role) && doctorId != null) {
                    List<Map<String, Object>> appts = new AppointmentDAO().listForDoctor(doctorId);
                    long todayCnt = appts.stream().filter(a -> LocalDate.now(DBConfig.getAppZoneId()).toString().equals(a.get("appointmentDate"))).count();
                    ans = "You currently have " + todayCnt + " scheduled consultation(s) for today in DocSlot.";
                } else {
                    ans = "Personal appointment details are scoped to patient and doctor accounts. Open DocSlot to view permitted schedules.";
                }
                saveMessage(conn, sessionId, "ASSISTANT", ans, "PERSONAL_APPOINTMENT", safeLang, "AUTHORIZED_APP_DATA", false);
                auditChat(conn, userId, role, "PERSONAL_APPOINTMENT", "AUTHORIZED_APP_DATA", null, "Minimal authorized appointment lookup.");
                return buildResponse(ans, "PERSONAL_APPOINTMENT", "AUTHORIZED_APP_DATA", safeLang, false, "docslot", null, false, null);
            }

            if (isPersonalMedicineQuery(low)) {
                String ans;
                if ("PATIENT".equals(role) && patientId != null) {
                    List<Map<String, Object>> today = new MedicineDAO().getDailyTimeline(patientId, LocalDate.now(DBConfig.getAppZoneId()));
                    long pending = today.stream().filter(m -> !"TAKEN".equals(m.get("status"))).count();
                    ans = "ta".equals(safeLang)
                            ? "இன்று உங்களுக்கு மொத்தம் " + today.size() + " மருந்து நினைவூட்டல்(கள்) உள்ளன (மீதமுள்ளவை: " + pending + "). விவரங்களுக்கு MediTrack-ஐத் திறக்கவும்."
                            : "You have " + today.size() + " scheduled medicine dose(s) today in MediTrack (" + pending + " pending). Open MediTrack to mark Taken or Missed.";
                } else {
                    ans = "Medicine schedules are linked to patient accounts. Open MediTrack for approved patient features.";
                }
                saveMessage(conn, sessionId, "ASSISTANT", ans, "PERSONAL_MEDICINES", safeLang, "AUTHORIZED_APP_DATA", false);
                auditChat(conn, userId, role, "PERSONAL_MEDICINES", "AUTHORIZED_APP_DATA", null, "Minimal authorized schedule count lookup.");
                return buildResponse(ans, "PERSONAL_MEDICINES", "AUTHORIZED_APP_DATA", safeLang, false, "meditrack", null, false, null);
            }

            // 4. MediCare Module Navigation & How-To Guidance
            String[] modGuidance = detectModuleGuidance(low, safeLang);
            if (modGuidance != null) {
                saveMessage(conn, sessionId, "ASSISTANT", modGuidance[1], modGuidance[0], safeLang, "APP_GUIDE", false);
                return buildResponse(modGuidance[1], modGuidance[0], "APP_GUIDE", safeLang, false, modGuidance[2], null, false, null);
            }

            // 5. General Healthcare / Medicine / Report Terminology (KB + Optional Configured External AI)
            String eduIntent = isReportTermQuery(low) ? "REPORT_TERM" : (low.contains("medicine") || low.contains("paracetamol") || low.contains("metformin") || low.contains("tablet") ? "MEDICINE_INFO" : "GENERAL_HEALTH");
            AiChatbotService.AiReply reply = aiService.answerEducationalQuery(cleanMsg, eduIntent, safeLang, consent);
            saveMessage(conn, sessionId, "ASSISTANT", reply.text(), eduIntent, safeLang, reply.providerUsed(), false);
            auditChat(conn, userId, role, eduIntent, reply.providerUsed(), reply.externalFailed() ? "FALLBACK_USED" : null, "Educational healthcare response");

            // Keep chat history minimized to most recent 40 messages per session
            pruneOldMessages(conn, sessionId);
            return buildResponse(reply.text(), eduIntent, reply.providerUsed(), safeLang, false, null, null, reply.externalFailed(), null);
        }
    }

    private Map<String, Object> ensureSession(Connection conn, int userId) throws SQLException {
        String sel = "SELECT session_id, session_uuid, preferred_language, ai_consent_accepted FROM ai_chat_sessions WHERE user_id = ? LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sel)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("sessionId", rs.getInt("session_id"));
                    m.put("sessionUuid", rs.getString("session_uuid"));
                    m.put("preferredLanguage", rs.getString("preferred_language"));
                    m.put("aiConsentAccepted", rs.getBoolean("ai_consent_accepted"));
                    return m;
                }
            }
        }
        String uuid = "MC-CHAT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        String ins = "INSERT INTO ai_chat_sessions (session_uuid, user_id, preferred_language, ai_consent_accepted) VALUES (?, ?, 'en', FALSE)";
        try (PreparedStatement ps = conn.prepareStatement(ins, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, uuid);
            ps.setInt(2, userId);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("sessionId", keys.getInt(1));
                m.put("sessionUuid", uuid);
                m.put("preferredLanguage", "en");
                m.put("aiConsentAccepted", false);
                return m;
            }
        }
    }

    private void saveMessage(Connection conn, int sessionId, String sender, String text,
                             String intentCode, String lang, String provider, boolean isEmerg) throws SQLException {
        String sql = "INSERT INTO ai_chat_messages (session_id, sender, message_text, intent_code, language_code, provider_used, is_emergency) VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, sessionId);
            ps.setString(2, sender);
            ps.setString(3, text);
            ps.setString(4, intentCode);
            ps.setString(5, lang);
            ps.setString(6, provider);
            ps.setBoolean(7, isEmerg);
            ps.executeUpdate();
        }
    }

    private void pruneOldMessages(Connection conn, int sessionId) {
        String sql = """
            DELETE FROM ai_chat_messages
            WHERE session_id = ?
              AND message_id NOT IN (
                  SELECT id FROM (
                      SELECT message_id AS id FROM ai_chat_messages WHERE session_id = ? ORDER BY message_id DESC LIMIT 40
                  ) AS recent
              )
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, sessionId);
            ps.setInt(2, sessionId);
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    private void auditChat(Connection conn, int userId, String role, String intent, String provider, String flag, String details) {
        String sql = "INSERT INTO ai_chat_audit (user_id, user_role, intent_code, provider_used, safety_flag, details) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, role);
            ps.setString(3, intent);
            ps.setString(4, provider);
            ps.setString(5, flag);
            ps.setString(6, details);
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    private Map<String, Object> buildResponse(String reply, String intent, String provider, String lang,
                                              boolean isEmerg, String navRoute, String navTab,
                                              boolean externalFailed, List<String> emergencyNumbers) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("replyText", reply);
        m.put("intentCode", intent);
        m.put("providerUsed", provider);
        m.put("languageCode", lang);
        m.put("isEmergency", isEmerg);
        m.put("navigateRoute", navRoute);
        m.put("navigateTab", navTab);
        m.put("externalProviderFailed", externalFailed);
        m.put("emergencyNumbers", emergencyNumbers);
        return m;
    }

    private boolean isEmergencyQuery(String l) {
        return l.contains("chest pain") || l.contains("heart attack") || l.contains("can't breathe") || l.contains("cannot breathe")
                || l.contains("difficulty breathing") || l.contains("shortness of breath") || l.contains("unconscious")
                || l.contains("severe bleeding") || l.contains("heavy bleeding") || l.contains("stroke") || l.contains("seizure")
                || l.contains("overdose") || l.contains("suicide") || l.contains("emergency help")
                || l.contains("நெஞ்சு வலி") || l.contains("மூச்சு") || l.contains("மயக்கம்") || l.contains("அவசர உதவி");
    }

    private boolean isUnsafeClinicalAction(String l) {
        return l.contains("prescribe me") || l.contains("which dose") || l.contains("how many mg")
                || l.contains("should i stop taking") || l.contains("diagnose me") || l.contains("do i have cancer")
                || l.contains("interpret my lab") || l.contains("diagnose my report") || l.contains("change my prescription");
    }

    private boolean isPersonalAppointmentQuery(String l) {
        return (l.contains("my ") || l.contains("என் ")) && (l.contains("appointment") || l.contains("token") || l.contains("சந்திப்பு") || l.contains("டோக்கன்"));
    }

    private boolean isPersonalMedicineQuery(String l) {
        return (l.contains("my ") || l.contains("do i have") || l.contains("today's") || l.contains("என் "))
                && (l.contains("medicine reminder") || l.contains("medicine schedule") || l.contains("medicines today") || l.contains("நினைவூட்டல்"));
    }

    private boolean isReportTermQuery(String l) {
        return l.contains("report") || l.contains("test result") || l.contains("haemoglobin") || l.contains("hemoglobin")
                || l.contains("cholesterol") || l.contains("cbc") || l.contains("creatinine") || l.contains("பரிசோதனை");
    }

    private String[] detectModuleGuidance(String l, String lang) {
        boolean ta = "ta".equals(lang);
        if (l.contains("nearby hospital") || l.contains("google maps") || l.contains("emergencyconnect") || l.contains("emergency services") || l.contains("மருத்துவமனை")) {
            return new String[]{
                    "GUIDE_EMERGENCY",
                    ta ? "அருகிலுள்ள 24x7 மருத்துவமனைகள், GPS தூரம் மற்றும் Google Maps வழியைப் பெற இடது மெனுவில் EmergencyConnect ஐத் திறக்கவும் (அல்லது 112 / 108 அழைக்கவும்)."
                       : "Open EmergencyConnect from the sidebar to locate nearby 24x7 hospitals via accurate GPS, view driving ETA, and launch turn-by-turn Google Maps directions (or call 112 / 108 immediately).",
                    "emergency"
            };
        }
        if ((l.contains("how") || l.contains("where") || l.contains("எப்படி") || l.contains("எங்கே")) && (l.contains("book") || l.contains("appointment") || l.contains("token") || l.contains("video consult"))) {
            return new String[]{
                    "GUIDE_DOCSLOT",
                    ta ? "மருத்துவர் சந்திப்பைப் பதிவு செய்ய DocSlot-க்குச் சென்று சிறப்புப் பிரிவு/மருத்துவர், தேதி மற்றும் நேரத்தைத் தேர்ந்தெடுத்து ₹200 UPI கட்டணத்தை நிறைவு செய்யவும். உங்கள் டோக்கன் & வீடியோ ஆலோசனை அங்கேயே தோன்றும்."
                       : "To book an appointment, open DocSlot, choose In-Person or Video Consultation, pick your doctor, date, and open slot, and complete the verified ₹200 UPI checkout. You can also track live tokens and waiting time inside DocSlot.",
                    "docslot"
            };
        }
        if ((l.contains("how") || l.contains("where") || l.contains("எப்படி") || l.contains("எங்கே")) && (l.contains("medicine") || l.contains("reminder") || l.contains("meditrack"))) {
            return new String[]{
                    "GUIDE_MEDITRACK",
                    ta ? "மருந்து நினைவூட்டல்களைச் சேர்க்க அல்லது இன்றைய அட்டவணையைப் பார்க்க MediTrack-ஐத் திறக்கவும்; + Add Medicine பொத்தானை அழுத்தவும்."
                       : "Open MediTrack from the sidebar to view today's medicine timeline, add a new reminder with timings and refill alerts, or mark doses as Taken or Missed.",
                    "meditrack"
            };
        }
        if (l.contains("bloodlink") || l.contains("search for donors") || l.contains("blood request") || l.contains("donor availability")) {
            return new String[]{
                    "GUIDE_BLOODLINK",
                    ta ? "இரத்த தானம் செய்பவர்களைத் தேட, அவசர இரத்தக் கோரிக்கை உருவாக்க, அல்லது தானியங்கி நேரத்தை மாற்ற BloodLink பக்கத்தைத் திறக்கவும்."
                       : "Open BloodLink from the sidebar to search privacy-protected donors by blood group and city, submit a blood request, or update your Donor Availability Calendar.",
                    "bloodlink"
            };
        }
        if (l.contains("healthcard") || l.contains("medical record") || l.contains("health record") || l.contains("upload a report") || l.contains("prescription")) {
            return new String[]{
                    "GUIDE_HEALTHCARD",
                    ta ? "உங்கள் டிஜிட்டல் மருத்துவப் பதிவுகள், அறிக்கைகள், மருந்துச் சீட்டுகள் மற்றும் MediCare One-ID-ஐப் பார்க்க HealthCard பக்கத்தைத் திறக்கவும்."
                       : "Open HealthCard from the sidebar to view your medical timeline, download authorized prescriptions, upload lab reports safely, and manage your MediCare One-ID & QR access.",
                    "healthcard"
            };
        }
        return null;
    }
}
