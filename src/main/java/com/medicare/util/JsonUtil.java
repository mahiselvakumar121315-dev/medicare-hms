package com.medicare.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON serialization/deserialization helpers using Jackson.
 */
public final class JsonUtil {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);

    private JsonUtil() {}

    public static Map<String, Object> readJsonBody(HttpServletRequest req) throws IOException {
        try (InputStream is = req.getInputStream()) {
            byte[] bytes = is.readAllBytes();
            if (bytes.length == 0) {
                return new LinkedHashMap<>();
            }
            return MAPPER.readValue(bytes, new TypeReference<Map<String, Object>>() {});
        }
    }

    public static void sendJson(HttpServletResponse resp, int status, Object payload) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        MAPPER.writeValue(resp.getWriter(), payload);
    }

    public static void sendSuccess(HttpServletResponse resp, String message, Object data) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        if (message != null) {
            body.put("message", message);
        }
        if (data != null) {
            body.put("data", data);
        }
        sendJson(resp, HttpServletResponse.SC_OK, body);
    }

    public static void sendCreated(HttpServletResponse resp, String message, Object data) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        if (message != null) {
            body.put("message", message);
        }
        if (data != null) {
            body.put("data", data);
        }
        sendJson(resp, HttpServletResponse.SC_CREATED, body);
    }

    public static void sendError(HttpServletResponse resp, int status, String error) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("error", error);
        sendJson(resp, status, body);
    }
}
