package com.medicare.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicare.config.DBConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/**
 * Controlled AI Provider Bridge + Reviewed Healthcare Knowledge Base for the MediCare AI Medical Assistant.
 * - Keeps API keys strictly server-side (never returned to browser).
 * - Enforces request timeouts, single retry, and response safety verification.
 * - Never ships full patient medical records to third-party AI APIs.
 */
public class AiChatbotService {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public record AiReply(String text, String providerUsed, boolean externalFailed) {}

    public String getConfiguredMode() {
        return DBConfig.getConfig("MEDICARE_AI_MODE", "ai.provider.mode", "AUTO").toUpperCase();
    }

    public boolean isExternalProviderConfigured() {
        String key = DBConfig.getConfig("MEDICARE_AI_API_KEY", "ai.provider.api_key", "");
        String mode = getConfiguredMode();
        return !key.isBlank() && !"MEDICAL_KB_ONLY".equals(mode);
    }

    public AiReply answerEducationalQuery(String userMessage, String intentCode, String languageCode, boolean externalConsentAccepted) {
        String lang = Set.of("en", "ta", "hi", "te", "ml").contains(languageCode) ? languageCode : "en";
        String kb = lookupReviewedMedicalKb(userMessage, intentCode, lang);

        String mode = getConfiguredMode();
        String apiKey = DBConfig.getConfig("MEDICARE_AI_API_KEY", "ai.provider.api_key", "");
        boolean canCallExternal = !"MEDICAL_KB_ONLY".equals(mode) && !apiKey.isBlank() && externalConsentAccepted;

        if (canCallExternal) {
            try {
                String provider = "OPENAI".equals(mode) || (apiKey.startsWith("sk-") && !"GEMINI".equals(mode))
                        ? "OPENAI" : "GEMINI";
                String aiText = "OPENAI".equals(provider)
                        ? callOpenAi(apiKey, userMessage, lang)
                        : callGemini(apiKey, userMessage, lang);
                String safeText = enforceResponseSafety(aiText, lang);
                if (safeText != null && !safeText.isBlank()) {
                    return new AiReply(safeText, provider, false);
                }
            } catch (Exception ex) {
                if (kb != null) {
                    return new AiReply(kb + "\n\n(Note: External AI service timed out; served from MediCare's reviewed medical knowledge base.)", "MEDICAL_KB_FALLBACK", true);
                }
                return new AiReply(fallbackUnavailableMessage(lang), "PROVIDER_UNAVAILABLE", true);
            }
        }

        if (kb != null) {
            return new AiReply(kb, "MEDICAL_KB", false);
        }
        return new AiReply(generalGuidanceMessage(lang), "MEDICAL_KB", false);
    }

    private String callGemini(String apiKey, String question, String lang) throws Exception {
        String model = DBConfig.getConfig("MEDICARE_AI_MODEL", "ai.provider.model", "gemini-2.0-flash");
        String systemPrompt = buildSystemPrompt(lang);
        Map<String, Object> payload = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                "contents", List.of(Map.of("parts", List.of(Map.of("text", question)))),
                "generationConfig", Map.of("temperature", 0.3, "maxOutputTokens", 380)
        );
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + apiKey;
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(getTimeoutMs()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)))
                .build();

        HttpResponse<String> resp = sendWithSingleRetry(req);
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("AI provider unavailable");
        }
        JsonNode root = MAPPER.readTree(resp.body());
        return root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
    }

    private String callOpenAi(String apiKey, String question, String lang) throws Exception {
        String model = DBConfig.getConfig("MEDICARE_AI_MODEL", "ai.provider.model", "gpt-4o-mini");
        Map<String, Object> payload = Map.of(
                "model", model,
                "temperature", 0.3,
                "max_tokens", 380,
                "messages", List.of(
                        Map.of("role", "system", "content", buildSystemPrompt(lang)),
                        Map.of("role", "user", "content", question)
                )
        );
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.openai.com/v1/chat/completions"))
                .timeout(Duration.ofMillis(getTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)))
                .build();

        HttpResponse<String> resp = sendWithSingleRetry(req);
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("AI provider unavailable");
        }
        JsonNode root = MAPPER.readTree(resp.body());
        return root.path("choices").path(0).path("message").path("content").asText("");
    }

    private HttpResponse<String> sendWithSingleRetry(HttpRequest req) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() >= 500 && attempt == 0) continue;
                return resp;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("AI request failed");
    }

    private int getTimeoutMs() {
        try {
            return Math.max(2000, Math.min(15000,
                    Integer.parseInt(DBConfig.getConfig("MEDICARE_AI_TIMEOUT_MS", "ai.provider.timeout_ms", "8000"))));
        } catch (NumberFormatException e) {
            return 8000;
        }
    }

    private String buildSystemPrompt(String lang) {
        String langLabel = switch (lang) {
            case "ta" -> "Tamil (தமிழ்)";
            case "hi" -> "Hindi";
            case "te" -> "Telugu";
            case "ml" -> "Malayalam";
            default -> "English";
        };
        return "You are the MediCare Educational Healthcare Assistant. Answer in " + langLabel + " using simple, clear, factual language (max 4 short sentences). "
                + "Strict clinical safety rules: Never prescribe medications, never suggest drug dosages, never tell a user to start/stop medicine, "
                + "never diagnose diseases or interpret personal lab values as confirmed conditions, and always direct clinical decisions to a licensed doctor or pharmacist. "
                + "Do not fabricate medical facts or statistics.";
    }

    private String enforceResponseSafety(String text, String lang) {
        if (text == null) return null;
        String clean = text.replaceAll("<[^>]*>", "").trim();
        if (clean.length() > 1400) clean = clean.substring(0, 1400) + "...";
        String low = clean.toLowerCase();
        if (low.contains("you should take ") && low.contains("mg")) {
            return "ta".equals(lang)
                    ? "மருந்து அளவை (dosage) நான் பரிந்துரைக்க முடியாது. உங்கள் மருத்துவர் அல்லது மருந்தாளரை அணுகவும்."
                    : "For safety, I cannot recommend medication dosages or prescribe medicines. Please consult your doctor or licensed pharmacist.";
        }
        return clean;
    }

    public String lookupReviewedMedicalKb(String q, String intentCode, String lang) {
        String l = q.toLowerCase();
        boolean ta = "ta".equals(lang);

        if (l.contains("blood pressure") || l.contains("hypertension") || l.contains("bp") || l.contains("இரத்த அழுத்தம்")) {
            return ta
                    ? "இரத்த அழுத்தம் (Blood Pressure) என்பது இரத்தக் குழாய் சுவர்களில் இரத்தம் செலுத்தும் அழுத்தமாகும். இது பொதுவாக சிஸ்டாலிக் (systolic - மேல் எண்) மற்றும் டயஸ்டாலிக் (diastolic - கீழ் எண்) என இரண்டு எண்களாக அளவிடப்படுகிறது. தனிப்பட்ட அளவீடுகளை மதிப்பிட உங்கள் மருத்துவரை அணுகவும்."
                    : "Blood pressure is the force of blood pushing against the walls of your arteries. It is usually recorded using two numbers: systolic pressure (top number, when the heart beats) and diastolic pressure (bottom number, when the heart rests). A healthcare professional can assess your individual readings.";
        }
        if (l.contains("diabetes") || l.contains("blood sugar") || l.contains("glucose") || l.contains("நீரிழிவு") || l.contains("சர்க்கரை")) {
            return ta
                    ? "நீரிழிவு (Diabetes) என்பது உடல் இரத்த சர்க்கரையை (glucose) ஒழுங்குபடுத்தும் விதத்தை பாதிக்கும் ஒரு நிலை ஆகும். உணவுமுறை, உடற்பயிற்சி மற்றும் மருத்துவரின் ஆலோசனை மூலம் இதைக் கட்டுப்படுத்தலாம். தனிப்பட்ட சிகிச்சைக்கு தகுதிவாய்ந்த மருத்துவரை அணுகவும்."
                    : "Diabetes is a condition that affects how the body regulates blood glucose (sugar). Regular monitoring, balanced nutrition, and guided care help manage it safely. A qualified healthcare professional can assess and advise on individual care.";
        }
        if (l.contains("healthy lifestyle") || l.contains("stay healthy") || l.contains("wellness") || l.contains("ஆரோக்கிய")) {
            return ta
                    ? "ஆரோக்கியமான வாழ்க்கை முறைக்கு: தினமும் போதுமான தண்ணீர் குடிக்கவும், காய்கறிகள் மற்றும் முழு தானியங்களுடன் சமச்சீரான உணவை உண்ணவும், வாரத்திற்கு குறைந்தது 150 நிமிடங்கள் மிதமான உடற்பயிற்சி செய்யவும், 7-8 மணி நேரம் தூங்கவும், மேலும் மருத்துவர் பரிந்துரைத்த பரிசோதனைகளைத் தவறாமல் செய்யவும்."
                    : "To support a healthy lifestyle: eat balanced meals rich in vegetables and whole foods, stay well hydrated, aim for regular physical activity, maintain consistent 7–8 hour sleep routines, avoid tobacco, and attend scheduled preventive check-ups with your doctor.";
        }
        if (l.contains("haemoglobin") || l.contains("hemoglobin") || l.contains("hb") || l.contains("ஹீமோகுளோபின்")) {
            return ta
                    ? "ஹீமோகுளோபின் (Haemoglobin) என்பது சிவப்பு இரத்த அணுக்களில் உள்ள ஒரு புரதமாகும், இது நுரையீரலில் இருந்து உடலின் மற்ற பகுதிகளுக்கு ஆக்ஸிஜனை எடுத்துச் செல்கிறது. சாதாரண அளவு வயது மற்றும் பாலினத்தைப் பொறுத்து மாறுபடும்; உங்கள் ஆய்வக அறிக்கையை உங்கள் மருத்துவர் சரியாக விளக்குவார்."
                    : "Haemoglobin is an iron-rich protein inside red blood cells that carries oxygen from your lungs throughout your body. Reference ranges vary by age and sex. This is general educational terminology only — please ask your doctor to interpret your personal HealthCard report.";
        }
        if (l.contains("cholesterol") || l.contains("lipid") || l.contains("கொலஸ்ட்ரால்")) {
            return ta
                    ? "கொலஸ்ட்ரால் பரிசோதனை (Lipid Profile) இரத்தத்தில் உள்ள HDL ('நல்ல' கொழுப்பு), LDL, மற்றும் டிரைகிளிசரைடுகளின் அளவை அளவிடுகிறது. இதய ஆரோக்கியத்தை மதிப்பிட உங்கள் மருத்துவர் இந்த முடிவுகளை உங்கள் முழு மருத்துவ வரலாற்றுடன் சேர்த்துப் பார்ப்பார்."
                    : "A cholesterol (lipid) blood test generally checks levels of LDL, HDL, total cholesterol, and triglycerides in your blood to help assess cardiovascular health. An abnormal lab figure alone does not establish a diagnosis — your doctor reviews it alongside your overall health.";
        }
        if (l.contains("paracetamol") || l.contains("acetaminophen") || l.contains("பாராசிட்டமால்")) {
            return ta
                    ? "பாராசிட்டமால் (Paracetamol) பொதுவாக காய்ச்சல் மற்றும் லேசான/மிதமான வலியைக் குறைக்கப் பயன்படும் மருந்தாகும். மருத்துவர் அல்லது மருந்தாளர் பரிந்துரைத்த அளவைத் தாண்டி எடுத்துக்கொள்ளக் கூடாது; கல்லீரல் பிரச்சினைகள் உள்ளவர்கள் மருத்துவரின் ஆலோசனை பெற வேண்டும்."
                    : "Paracetamol (acetaminophen) is commonly used as general educational category medicine for reducing fever and mild-to-moderate pain. Always follow your licensed doctor's or pharmacist's instructions, check other combination medicines to avoid accidental extra doses, and seek medical advice before starting or stopping any medication.";
        }
        if (l.contains("metformin") || l.contains("amoxicillin") || l.contains("ibuprofen") || l.contains("this medicine") || l.contains("medicine used for") || l.contains("மருந்து")) {
            return ta
                    ? "ஒவ்வொரு மருந்தும் குறிப்பிட்ட மருத்துவப் பயன்பாடு மற்றும் பாதுகாப்பு எச்சரிக்கைகளைக் கொண்டுள்ளது (எ.கா. உணவுடன் எடுத்தல், மருந்து ஒவ்வாமை). உங்கள் குறிப்பிட்ட மருந்து மற்றும் அளவைப் பற்றி அறிய MediTrack பட்டியலைப் பார்க்கவும் அல்லது உங்கள் மருத்துவர்/மருந்தாளரிடம் கேட்கவும்."
                    : "Each medicine is used for specific conditions and carries distinct safety precautions such as allergy checks, food timing, or interactions. MediCare preserves your doctor-approved prescriptions verbatim — please consult your prescribing doctor or licensed pharmacist for personal guidance on any specific medicine.";
        }
        if ("REPORT_TERM".equals(intentCode)) {
            return ta
                    ? "இரத்தப் பரிசோதனை அல்லது மருத்துவ அறிக்கைச் சொற்களின் பொதுவான அர்த்தத்தை நான் விளக்க முடியும். ஆனால், உங்கள் தனிப்பட்ட HealthCard அறிக்கையை வைத்து நான் நோய் கண்டறிதல் (diagnosis) செய்ய முடியாது; சரியான விளக்கத்திற்கு உங்கள் மருத்துவரை அணுகவும்."
                    : "I can explain common medical test terms (like haemoglobin, cholesterol, blood glucose, or CBC) in plain language. However, an explanation is not a clinical diagnosis — please consult your doctor to interpret your personal HealthCard reports.";
        }
        return null;
    }

    private String fallbackUnavailableMessage(String lang) {
        return "ta".equals(lang)
                ? "தற்போது வெளிப்புற AI சேவை கிடைக்கவில்லை. MediCare வழிகாட்டுதல்கள் (DocSlot, MediTrack, BloodLink, HealthCard, EmergencyConnect) மற்றும் பொதுவான மருத்துவத் தகவல்களுக்கு மீண்டும் முயற்சிக்கவும் அல்லது மருத்துவரை அணுகவும்."
                : "The external AI provider is currently unavailable or timed out. Please retry shortly, or ask about MediCare modules (MediTrack, DocSlot, BloodLink, HealthCard, EmergencyConnect) or general health definitions.";
    }

    private String generalGuidanceMessage(String lang) {
        return "ta".equals(lang)
                ? "நான் பொதுவான மருத்துவத் தகவல்கள் (இரத்த அழுத்தம், நீரிழிவு, ஹீமோகுளோபின், கொலஸ்ட்ரால்), உங்கள் MediCare சந்திப்புகள்/மருந்து நினைவூட்டல்கள், மற்றும் DocSlot / MediTrack / BloodLink / HealthCard / EmergencyConnect வழிகாட்டுதல்களில் உதவ முடியும். குறிப்பிட்ட அறிகுறிகளுக்கு மருத்துவரை அணுகவும்."
                : "I can help explain general health topics (e.g., blood pressure, diabetes, haemoglobin, cholesterol), safety precautions for medicines, and how to use MediTrack, DocSlot, BloodLink, HealthCard, or EmergencyConnect. For personal medical advice or diagnosis, please consult a qualified doctor.";
    }
}
