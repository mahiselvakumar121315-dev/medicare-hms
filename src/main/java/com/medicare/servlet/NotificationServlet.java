package com.medicare.servlet;

import com.medicare.dao.NotificationDAO;
import com.medicare.util.JsonUtil;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Integrated Notification System API.
 */
public class NotificationServlet extends HttpServlet {
    private final NotificationDAO notificationDAO = new NotificationDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("notifications", notificationDAO.listForUser(userId, 50));
            data.put("unreadCount", notificationDAO.countUnread(userId));
            JsonUtil.sendSuccess(resp, "Notifications fetched", data);
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to load notifications.");
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        int userId = (Integer) session.getAttribute("userId");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();

        try {
            if ("/read-all".equals(path)) {
                int updated = notificationDAO.markAllRead(userId);
                JsonUtil.sendSuccess(resp, "All notifications marked as read.", Map.of("updated", updated));
            } else if (path.matches("^/\\d+/read$")) {
                int id = Integer.parseInt(path.split("/")[1]);
                boolean ok = notificationDAO.markRead(id, userId);
                if (!ok) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Notification not found.");
                    return;
                }
                JsonUtil.sendSuccess(resp, "Notification marked as read.", null);
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Unknown notification endpoint.");
            }
        } catch (SQLException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to update notification.");
        }
    }
}
