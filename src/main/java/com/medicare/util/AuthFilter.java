package com.medicare.util;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.Set;

/**
 * Security filter enforcing session authentication, RBAC boundaries, CSRF validation, and CSP/security headers.
 */
public class AuthFilter implements Filter {
    private static final Set<String> PUBLIC_API_PATHS = Set.of(
            "/api/auth/login",
            "/api/auth/register",
            "/api/auth/register-otp/send",
            "/api/auth/forgot-password",
            "/api/auth/reset-password",
            "/api/health"
    );

    private static final Set<String> STATE_CHANGING_METHODS = Set.of("POST", "PUT", "DELETE", "PATCH");

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;

        resp.setHeader("X-Content-Type-Options", "nosniff");
        resp.setHeader("X-Frame-Options", "SAMEORIGIN");
        resp.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        resp.setHeader("Content-Security-Policy",
                "default-src 'self'; " +
                "script-src 'self' 'unsafe-inline'; " +
                "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; " +
                "font-src 'self' https://fonts.gstatic.com data:; " +
                "img-src 'self' data: blob: https://maps.gstatic.com https://*.googleapis.com; " +
                "connect-src 'self'; " +
                "media-src 'self' blob:; " +
                "frame-src 'self' https://maps.google.com https://www.google.com; " +
                "frame-ancestors 'self'");

        String path = req.getRequestURI();
        String ctx = req.getContextPath();
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }

        if (path.equals("/") || path.endsWith(".html") || path.endsWith(".css") || path.endsWith(".js") || path.endsWith(".json")) {
            resp.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
            resp.setHeader("Pragma", "no-cache");
        }

        if (path.startsWith("/api/")) {
            resp.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
            String method = req.getMethod() == null ? "GET" : req.getMethod().toUpperCase();
            if (PUBLIC_API_PATHS.contains(path) || ("GET".equals(method) && ("/api/preferences/language".equals(path) || "/api/preferences/theme".equals(path)))) {
                chain.doFilter(request, response);
                return;
            }

            HttpSession session = req.getSession(false);
            if (session == null || session.getAttribute("userId") == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED,
                        "Session expired or not authenticated. Please log in.");
                return;
            }

            // CSRF enforcement on authenticated state-changing requests (excluding /api/auth/logout)
            if (STATE_CHANGING_METHODS.contains(method) && !"/api/auth/logout".equals(path)) {
                String sessionCsrf = (String) session.getAttribute("csrfToken");
                String headerCsrf = req.getHeader("X-CSRF-Token");
                if (sessionCsrf == null || headerCsrf == null || !sessionCsrf.equals(headerCsrf)) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                            "Missing or invalid CSRF security token.");
                    return;
                }
            }

            String role = (String) session.getAttribute("role");
            if (path.startsWith("/api/admin") && !"ADMIN".equals(role)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                        "Administrator access required.");
                return;
            }
            if (path.startsWith("/api/reception") && !"RECEPTIONIST".equals(role) && !"ADMIN".equals(role)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN,
                        "Receptionist or Administrator access required.");
                return;
            }
        }

        chain.doFilter(request, response);
    }
}
