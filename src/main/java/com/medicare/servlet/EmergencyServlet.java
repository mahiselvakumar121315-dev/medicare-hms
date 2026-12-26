package com.medicare.servlet;

import com.medicare.service.EmergencyMapsService;
import com.medicare.util.JsonUtil;
import com.medicare.util.ValidationUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

/**
 * Authenticated EmergencyConnect GPS, Google Places API (New), and Routes API Servlet (/api/emergency/*).
 */
public class EmergencyServlet extends HttpServlet {
    private final EmergencyMapsService mapsService = new EmergencyMapsService();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String role = (String) session.getAttribute("role");
        Integer patientId = (Integer) session.getAttribute("patientId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        Map<String, Object> body = JsonUtil.readJsonBody(req);

        try {
            if ("/nearby".equals(path)) {
                Double lat = toDouble(body.get("lat"));
                Double lng = toDouble(body.get("lng"));
                Integer radius = body.get("radiusMeters") != null ? Integer.parseInt(body.get("radiusMeters").toString()) : null;
                String city = ValidationUtil.str(body, "city");
                Map<String, Object> data = mapsService.findNearbyHospitals(userId, role, patientId, lat, lng, radius, city);
                JsonUtil.sendSuccess(resp, "Nearby emergency facilities loaded", data);
            } else if ("/route".equals(path)) {
                Double oLat = toDouble(body.get("originLat"));
                Double oLng = toDouble(body.get("originLng"));
                Double dLat = toDouble(body.get("destLat"));
                Double dLng = toDouble(body.get("destLng"));
                if (oLat == null || oLng == null || dLat == null || dLng == null) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Origin and destination GPS coordinates are required.");
                    return;
                }
                String destName = ValidationUtil.str(body, "destName");
                Map<String, Object> data = mapsService.computeEmergencyRoute(userId, oLat, oLng, dLat, dLng, destName);
                JsonUtil.sendSuccess(resp, "Emergency route computed", data);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown emergency endpoint.");
            }
        } catch (IllegalArgumentException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, e.getMessage());
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Emergency directory lookup failed.");
        }
    }

    private Double toDouble(Object v) {
        if (v == null || v.toString().isBlank()) return null;
        try {
            return Double.parseDouble(v.toString());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid numeric coordinate value.");
        }
    }
}
