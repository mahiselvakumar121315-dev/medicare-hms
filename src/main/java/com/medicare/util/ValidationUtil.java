package com.medicare.util;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Server-side validation utilities for inputs, dates, medical categories, blood groups, and file uploads.
 */
public final class ValidationUtil {
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern USERNAME_PATTERN =
            Pattern.compile("^[A-Za-z0-9._-]{3,40}$");
    private static final Pattern PHONE_PATTERN =
            Pattern.compile("^[+]?[0-9\\-()\\s]{7,20}$");
    private static final Pattern DOSAGE_PATTERN =
            Pattern.compile("^[0-9]+(\\.[0-9]+)?\\s*[A-Za-z/%]+(\\s*/\\s*[A-Za-z0-9]+)?$");

    public static final Set<String> VALID_BLOOD_GROUPS = Set.of(
            "A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-"
    );
    public static final Set<String> ALLOWED_FILE_EXTENSIONS = Set.of(
            "pdf", "png", "jpg", "jpeg", "txt", "csv"
    );
    public static final long MAX_UPLOAD_BYTES = 5L * 1024L * 1024L; // 5 MB

    private ValidationUtil() {}

    public static String str(Map<String, Object> map, String key) {
        Object val = map.get(key);
        return val == null ? null : val.toString().trim();
    }

    public static Integer intVal(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val == null || val.toString().isBlank()) return null;
        if (val instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(val.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Double doubleVal(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val == null || val.toString().isBlank()) return null;
        if (val instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(val.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static boolean boolVal(Map<String, Object> map, String key, boolean def) {
        Object val = map.get(key);
        if (val == null) return def;
        if (val instanceof Boolean b) return b;
        return Boolean.parseBoolean(val.toString().trim());
    }

    public static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public static boolean isValidEmail(String email) {
        return email != null && EMAIL_PATTERN.matcher(email.trim()).matches();
    }

    public static boolean isValidUsername(String username) {
        return username != null && USERNAME_PATTERN.matcher(username.trim()).matches();
    }

    public static boolean isValidPhone(String phone) {
        return phone != null && PHONE_PATTERN.matcher(phone.trim()).matches();
    }

    public static boolean isValidBloodGroup(String bg) {
        return bg != null && VALID_BLOOD_GROUPS.contains(bg.trim().toUpperCase());
    }

    public static boolean isValidDosage(String dosage) {
        if (isBlank(dosage)) return false;
        String d = dosage.trim();
        return DOSAGE_PATTERN.matcher(d).matches() || d.matches("^[0-9]+(\\.[0-9]+)?\\s+(tablet|tablets|capsule|capsules|puff|puffs|drop|drops|ml|mg|mcg|g|iu|IU|units)$");
    }

    public static LocalDate parseDate(String s) {
        if (isBlank(s)) return null;
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static LocalTime parseTime(String s) {
        if (isBlank(s)) return null;
        try {
            return LocalTime.parse(s.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static String getFileExtension(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) return "";
        return fileName.substring(dot + 1).toLowerCase();
    }

    public static boolean isAllowedFileExtension(String fileName) {
        return ALLOWED_FILE_EXTENSIONS.contains(getFileExtension(fileName));
    }

    public static String sanitizeFilename(String name) {
        if (name == null) return "report";
        String base = name.replace("\\", "/");
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        return base.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
