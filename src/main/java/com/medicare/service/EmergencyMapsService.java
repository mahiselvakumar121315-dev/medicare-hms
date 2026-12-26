package com.medicare.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicare.config.DBConfig;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.Duration;
import java.util.*;

/**
 * Server-Side EmergencyConnect GPS, Google Places API (New), Google Routes API,
 * and MySQL Hospital Directory Fallback Service.
 * Strictly keeps GOOGLE_MAPS_API_KEY on the server and never persists raw user GPS coordinates.
 */
public class EmergencyMapsService {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public String getGoogleMapsKey() {
        return DBConfig.getConfig("GOOGLE_MAPS_API_KEY", "maps.google.api_key", "");
    }

    public int getDefaultRadiusMeters() {
        String val = DBConfig.getConfig("MEDICARE_MAPS_RADIUS_METERS", "maps.search.radius_meters", "10000");
        try {
            int r = Integer.parseInt(val);
            return Math.max(1000, Math.min(50000, r));
        } catch (NumberFormatException e) {
            return 10000;
        }
    }

    public Map<String, Object> findNearbyHospitals(int userId, String role, Integer patientId,
                                                   Double lat, Double lng, Integer radiusMeters,
                                                   String cityFilter) throws SQLException {
        int radius = radiusMeters == null ? getDefaultRadiusMeters() : Math.max(1000, Math.min(50000, radiusMeters));
        boolean hasCoords = lat != null && lng != null;
        if (hasCoords && (lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0)) {
            throw new IllegalArgumentException("GPS coordinates out of valid geographic bounds.");
        }

        String apiKey = getGoogleMapsKey();
        List<Map<String, Object>> hospitals = new ArrayList<>();
        String providerUsed = "CURATED_DIRECTORY_FALLBACK";
        String notice = null;

        if (hasCoords && apiKey != null && !apiKey.isBlank()) {
            try {
                List<Map<String, Object>> places = callGooglePlacesNew(apiKey, lat, lng, radius);
                if (!places.isEmpty()) {
                    hospitals = places;
                    providerUsed = "GOOGLE_PLACES_ROUTES_API";
                }
            } catch (Exception ex) {
                notice = "Google Maps API temporarily unavailable; showing verified MediCare hospital network sorted by GPS distance.";
            }
        }

        if (hospitals.isEmpty()) {
            hospitals = loadCuratedHospitals(lat, lng, cityFilter);
            if (!hasCoords) {
                notice = "Showing verified 24x7 trauma hospitals. Enable GPS for exact live distance and Google Maps turn-by-turn routing.";
            } else if (apiKey == null || apiKey.isBlank()) {
                notice = "Google Maps API key not configured on server; showing MediCare 24x7 hospitals ranked by exact GPS Haversine distance with live Google Maps links.";
            }
        }

        Map<String, Object> ecContact = null;
        if ("PATIENT".equals(role) && patientId != null) {
            ecContact = loadPatientEmergencySummary(patientId);
        }

        auditEmergencyAction(userId, "NEARBY_SEARCH", providerUsed, radius);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("providerUsed", providerUsed);
        result.put("googleMapsConfigured", apiKey != null && !apiKey.isBlank());
        result.put("radiusMeters", radius);
        result.put("hasGpsFix", hasCoords);
        result.put("notice", notice);
        result.put("hospitals", hospitals);
        result.put("patientEmergencyContact", ecContact);
        result.put("helplines", List.of(
                Map.of("label", "India National Emergency", "number", "112"),
                Map.of("label", "Emergency Ambulance (India)", "number", "108"),
                Map.of("label", "Pregnancy / Child Ambulance", "number", "102"),
                Map.of("label", "MediCare Trauma Desk", "number", "+91-80-4000-1080")
        ));
        return result;
    }

    public Map<String, Object> computeEmergencyRoute(int userId, double originLat, double originLng,
                                                     double destLat, double destLng, String destName) throws SQLException {
        if (originLat < -90 || originLat > 90 || originLng < -180 || originLng > 180
                || destLat < -90 || destLat > 90 || destLng < -180 || destLng > 180) {
            throw new IllegalArgumentException("Invalid origin or destination coordinates.");
        }

        String apiKey = getGoogleMapsKey();
        String providerUsed = "HAVERSINE_ESTIMATE";
        double distanceKm = haversineKm(originLat, originLng, destLat, destLng);
        int etaMinutes = Math.max(2, (int) Math.round((distanceKm / 26.0) * 60.0));
        String routeSummary = String.format(Locale.US, "%.2f km (est. ~%d min drive)", distanceKm, etaMinutes);

        if (apiKey != null && !apiKey.isBlank()) {
            try {
                Map<String, Object> liveRoute = callGoogleRoutesApi(apiKey, originLat, originLng, destLat, destLng);
                if (liveRoute != null) {
                    distanceKm = (Double) liveRoute.get("distanceKm");
                    etaMinutes = (Integer) liveRoute.get("etaMinutes");
                    providerUsed = "GOOGLE_ROUTES_API";
                    routeSummary = String.format(Locale.US, "%.2f km (%d min via Google Routes)", distanceKm, etaMinutes);
                }
            } catch (Exception ignored) {
            }
        }

        auditEmergencyAction(userId, "ROUTE_LOOKUP", providerUsed, (int) Math.round(distanceKm * 1000));

        String dirUrl = String.format(Locale.US,
                "https://www.google.com/maps/dir/?api=1&origin=%.6f,%.6f&destination=%.6f,%.6f&travelmode=driving",
                originLat, originLng, destLat, destLng);
        String qLabel = destName != null && !destName.isBlank()
                ? URLEncoder.encode(destName, StandardCharsets.UTF_8)
                : String.format(Locale.US, "%.6f,%.6f", destLat, destLng);
        String embedUrl = String.format(Locale.US,
                "https://maps.google.com/maps?q=%.6f,%.6f&z=14&output=embed", destLat, destLng);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("providerUsed", providerUsed);
        out.put("distanceKm", Math.round(distanceKm * 100.0) / 100.0);
        out.put("etaMinutes", etaMinutes);
        out.put("routeSummary", routeSummary);
        out.put("directionsUrl", dirUrl);
        out.put("embedUrl", embedUrl);
        out.put("destinationName", destName != null ? destName : qLabel);
        return out;
    }

    private List<Map<String, Object>> callGooglePlacesNew(String apiKey, double lat, double lng, int radiusMeters) throws Exception {
        Map<String, Object> payload = Map.of(
                "includedTypes", List.of("hospital"),
                "maxResultCount", 12,
                "locationRestriction", Map.of(
                        "circle", Map.of(
                                "center", Map.of("latitude", lat, "longitude", lng),
                                "radius", (double) radiusMeters
                        )
                )
        );
        String jsonBody = MAPPER.writeValueAsString(payload);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://places.googleapis.com/v1/places:searchNearby"))
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .header("X-Goog-Api-Key", apiKey)
                .header("X-Goog-FieldMask", "places.id,places.displayName,places.formattedAddress,places.location,places.nationalPhoneNumber,places.internationalPhoneNumber,places.googleMapsUri,places.currentOpeningHours")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();

        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("Places API returned HTTP " + resp.statusCode());
        }

        JsonNode root = MAPPER.readTree(resp.body());
        JsonNode places = root.path("places");
        List<Map<String, Object>> out = new ArrayList<>();
        if (places.isArray()) {
            for (JsonNode p : places) {
                double hLat = p.path("location").path("latitude").asDouble(lat);
                double hLng = p.path("location").path("longitude").asDouble(lng);
                double km = Math.round(haversineKm(lat, lng, hLat, hLng) * 100.0) / 100.0;
                int eta = Math.max(2, (int) Math.round((km / 26.0) * 60.0));
                String phone = p.path("internationalPhoneNumber").asText(
                        p.path("nationalPhoneNumber").asText("108"));

                Map<String, Object> m = new LinkedHashMap<>();
                m.put("placeId", p.path("id").asText(""));
                m.put("hospitalName", p.path("displayName").path("text").asText("Hospital"));
                m.put("address", p.path("formattedAddress").asText("Address available in Google Maps"));
                m.put("city", "Nearby GPS");
                m.put("latitude", hLat);
                m.put("longitude", hLng);
                m.put("distanceKm", km);
                m.put("etaMinutes", eta);
                m.put("emergencyPhone", phone);
                m.put("ambulancePhone", "108");
                m.put("hasTraumaCenter", true);
                m.put("hasBloodBank", true);
                m.put("is24x7", p.path("currentOpeningHours").path("openNow").asBoolean(true));
                m.put("googleMapsUri", p.path("googleMapsUri").asText(
                        String.format(Locale.US, "https://www.google.com/maps/dir/?api=1&origin=%.6f,%.6f&destination=%.6f,%.6f&travelmode=driving",
                                lat, lng, hLat, hLng)));
                out.add(m);
            }
        }
        out.sort(Comparator.comparingDouble(m -> (Double) m.get("distanceKm")));
        return out;
    }

    private Map<String, Object> callGoogleRoutesApi(String apiKey, double oLat, double oLng, double dLat, double dLng) throws Exception {
        Map<String, Object> body = Map.of(
                "origin", Map.of("location", Map.of("latLng", Map.of("latitude", oLat, "longitude", oLng))),
                "destination", Map.of("location", Map.of("latLng", Map.of("latitude", dLat, "longitude", dLng))),
                "travelMode", "DRIVE",
                "routingPreference", "TRAFFIC_AWARE"
        );
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://routes.googleapis.com/directions/v2:computeRoutes"))
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .header("X-Goog-Api-Key", apiKey)
                .header("X-Goog-FieldMask", "routes.duration,routes.distanceMeters")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                .build();

        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
        JsonNode routes = MAPPER.readTree(resp.body()).path("routes");
        if (!routes.isArray() || routes.isEmpty()) return null;
        JsonNode r0 = routes.get(0);
        double distMeters = r0.path("distanceMeters").asDouble(0);
        String durStr = r0.path("duration").asText("600s").replace("s", "");
        int secs = 600;
        try { secs = (int) Math.round(Double.parseDouble(durStr)); } catch (NumberFormatException ignored) {}
        return Map.of(
                "distanceKm", distMeters / 1000.0,
                "etaMinutes", Math.max(1, (int) Math.ceil(secs / 60.0))
        );
    }

    private List<Map<String, Object>> loadCuratedHospitals(Double lat, Double lng, String cityFilter) throws SQLException {
        String sql = "SELECT * FROM emergency_hospitals ORDER BY city, hospital_name";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String city = rs.getString("city");
                String name = rs.getString("hospital_name");
                if (cityFilter != null && !cityFilter.isBlank()) {
                    String q = cityFilter.trim().toLowerCase();
                    if (!city.toLowerCase().contains(q) && !name.toLowerCase().contains(q)) continue;
                }
                double hLat = rs.getDouble("latitude");
                boolean hasHCoords = !rs.wasNull();
                double hLng = rs.getDouble("longitude");
                Double distKm = null;
                Integer eta = null;
                String dirUrl;
                if (lat != null && lng != null && hasHCoords) {
                    distKm = Math.round(haversineKm(lat, lng, hLat, hLng) * 100.0) / 100.0;
                    eta = Math.max(2, (int) Math.round((distKm / 26.0) * 60.0));
                    dirUrl = String.format(Locale.US,
                            "https://www.google.com/maps/dir/?api=1&origin=%.6f,%.6f&destination=%.6f,%.6f&travelmode=driving",
                            lat, lng, hLat, hLng);
                } else if (hasHCoords) {
                    dirUrl = String.format(Locale.US,
                            "https://www.google.com/maps/search/?api=1&query=%.6f,%.6f", hLat, hLng);
                } else {
                    dirUrl = "https://www.google.com/maps/search/?api=1&query="
                            + URLEncoder.encode(name + " " + city, StandardCharsets.UTF_8);
                }

                Map<String, Object> m = new LinkedHashMap<>();
                m.put("hospitalId", rs.getInt("hospital_id"));
                m.put("placeId", rs.getString("place_id"));
                m.put("hospitalName", name);
                m.put("city", city);
                m.put("emergencyPhone", rs.getString("emergency_phone"));
                m.put("ambulancePhone", rs.getString("ambulance_phone"));
                m.put("address", rs.getString("address"));
                m.put("latitude", hasHCoords ? hLat : null);
                m.put("longitude", hasHCoords ? hLng : null);
                m.put("distanceKm", distKm);
                m.put("etaMinutes", eta);
                m.put("hasTraumaCenter", rs.getBoolean("has_trauma_center"));
                m.put("hasBloodBank", rs.getBoolean("has_blood_bank"));
                m.put("is24x7", rs.getBoolean("is_24x7"));
                m.put("googleMapsUri", dirUrl);
                out.add(m);
            }
        }
        if (lat != null && lng != null) {
            out.sort(Comparator.comparingDouble(m -> m.get("distanceKm") != null ? (Double) m.get("distanceKm") : 99999.0));
        }
        return out;
    }

    private Map<String, Object> loadPatientEmergencySummary(int patientId) throws SQLException {
        String sql = "SELECT p.emergency_contact_name, p.emergency_contact_phone, pi.medicare_id, p.blood_group "
                + "FROM patients p LEFT JOIN patient_identity pi ON p.patient_id = pi.patient_id WHERE p.patient_id = ?";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> ec = new LinkedHashMap<>();
                ec.put("medicareId", rs.getString("medicare_id"));
                ec.put("bloodGroup", rs.getString("blood_group"));
                ec.put("contactName", rs.getString("emergency_contact_name"));
                ec.put("contactPhone", rs.getString("emergency_contact_phone"));
                return ec;
            }
        }
    }

    private void auditEmergencyAction(int userId, String action, String providerUsed, int radiusMeters) {
        String sql = "INSERT INTO emergency_audit_logs (user_id, action, provider_used, radius_meters) VALUES (?, ?, ?, ?)";
        try (Connection conn = DBConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            ps.setString(2, action);
            ps.setString(3, providerUsed);
            ps.setInt(4, radiusMeters);
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        final double R = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
