package com.medicare;

import com.medicare.config.DBConfig;
import com.medicare.dao.AppointmentDAO;
import com.medicare.servlet.*;
import com.medicare.util.AuthFilter;
import jakarta.servlet.MultipartConfigElement;
import org.apache.catalina.Context;
import org.apache.catalina.Wrapper;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Embedded Apache Tomcat 10.1 entry point for MediCare Integrated Healthcare Management System.
 */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = DBConfig.getServerPort();
        Path webappPath = resolveWebappDirectory();
        Path baseDir = Files.createTempDirectory("medicare-tomcat-");
        baseDir.toFile().deleteOnExit();

        Tomcat tomcat = new Tomcat();
        tomcat.setPort(port);
        tomcat.setBaseDir(baseDir.toAbsolutePath().toString());
        tomcat.getConnector();

        Context ctx = tomcat.addContext("", webappPath.toAbsolutePath().toString());
        ctx.addWelcomeFile("index.html");
        ctx.setSessionTimeout(DBConfig.getSessionTimeoutMinutes());
        ctx.setUseHttpOnly(true);
        org.apache.tomcat.util.http.Rfc6265CookieProcessor cookieProc = new org.apache.tomcat.util.http.Rfc6265CookieProcessor();
        cookieProc.setSameSiteCookies("Lax");
        ctx.setCookieProcessor(cookieProc);

        // Static resource serving (HTML, CSS, JS, images) without requiring Jasper/JSP
        Wrapper defaultServlet = Tomcat.addServlet(ctx, "default", "org.apache.catalina.servlets.DefaultServlet");
        defaultServlet.addInitParameter("debug", "0");
        defaultServlet.addInitParameter("listings", "false");
        defaultServlet.setLoadOnStartup(1);
        ctx.addServletMappingDecoded("/", "default");

        // MIME mappings for static assets
        ctx.addMimeMapping("html", "text/html;charset=UTF-8");
        ctx.addMimeMapping("css", "text/css;charset=UTF-8");
        ctx.addMimeMapping("js", "application/javascript;charset=UTF-8");
        ctx.addMimeMapping("jpg", "image/jpeg");
        ctx.addMimeMapping("jpeg", "image/jpeg");
        ctx.addMimeMapping("png", "image/png");
        ctx.addMimeMapping("svg", "image/svg+xml");

        // Register Security & RBAC AuthFilter
        FilterDef authFilterDef = new FilterDef();
        authFilterDef.setFilterName("AuthFilter");
        authFilterDef.setFilterClass(AuthFilter.class.getName());
        ctx.addFilterDef(authFilterDef);

        FilterMap authFilterMap = new FilterMap();
        authFilterMap.setFilterName("AuthFilter");
        authFilterMap.addURLPattern("/*");
        ctx.addFilterMap(authFilterMap);

        // Register Servlets
        Tomcat.addServlet(ctx, "HealthServlet", new HealthServlet());
        ctx.addServletMappingDecoded("/api/health", "HealthServlet");

        Tomcat.addServlet(ctx, "AuthServlet", new AuthServlet());
        ctx.addServletMappingDecoded("/api/auth/*", "AuthServlet");

        Tomcat.addServlet(ctx, "DashboardServlet", new DashboardServlet());
        ctx.addServletMappingDecoded("/api/dashboard", "DashboardServlet");

        Tomcat.addServlet(ctx, "MediTrackServlet", new MediTrackServlet());
        ctx.addServletMappingDecoded("/api/meditrack/*", "MediTrackServlet");

        Tomcat.addServlet(ctx, "DocSlotServlet", new DocSlotServlet());
        ctx.addServletMappingDecoded("/api/docslot/*", "DocSlotServlet");

        Tomcat.addServlet(ctx, "BloodLinkServlet", new BloodLinkServlet());
        ctx.addServletMappingDecoded("/api/bloodlink/*", "BloodLinkServlet");

        Wrapper hcWrapper = Tomcat.addServlet(ctx, "HealthCardServlet", new HealthCardServlet());
        hcWrapper.setMultipartConfigElement(new MultipartConfigElement(
                DBConfig.getUploadDirectory().toString(),
                5L * 1024L * 1024L,
                6L * 1024L * 1024L,
                256 * 1024
        ));
        ctx.addServletMappingDecoded("/api/healthcard/*", "HealthCardServlet");

        Tomcat.addServlet(ctx, "NotificationServlet", new NotificationServlet());
        ctx.addServletMappingDecoded("/api/notifications/*", "NotificationServlet");

        Tomcat.addServlet(ctx, "AdminServlet", new AdminServlet());
        ctx.addServletMappingDecoded("/api/admin/*", "AdminServlet");

        Tomcat.addServlet(ctx, "ReceptionServlet", new ReceptionServlet());
        ctx.addServletMappingDecoded("/api/reception/*", "ReceptionServlet");

        Wrapper vcWrapper = Tomcat.addServlet(ctx, "VideoConsultationServlet", new VideoConsultationServlet());
        vcWrapper.setMultipartConfigElement(new MultipartConfigElement(
                DBConfig.getUploadDirectory().toString(),
                5L * 1024L * 1024L,
                6L * 1024L * 1024L,
                256 * 1024
        ));
        ctx.addServletMappingDecoded("/api/video/*", "VideoConsultationServlet");

        Tomcat.addServlet(ctx, "IdentityServlet", new IdentityServlet());
        ctx.addServletMappingDecoded("/api/identity/*", "IdentityServlet");

        Tomcat.addServlet(ctx, "LanguagePreferenceServlet", new LanguagePreferenceServlet());
        ctx.addServletMappingDecoded("/api/preferences/language", "LanguagePreferenceServlet");

        DonorCalendarServlet donorCalServlet = new DonorCalendarServlet();
        Tomcat.addServlet(ctx, "DonorCalendarServlet", donorCalServlet);
        ctx.addServletMappingDecoded("/api/donors/*", "DonorCalendarServlet");
        ctx.addServletMappingDecoded("/api/blood/*", "DonorCalendarServlet");

        Tomcat.addServlet(ctx, "VoiceCommandServlet", new VoiceCommandServlet());
        ctx.addServletMappingDecoded("/api/voice/command", "VoiceCommandServlet");
        ctx.addServletMappingDecoded("/api/voice/emergency", "VoiceCommandServlet");
        ctx.addServletMappingDecoded("/api/voice/admin", "VoiceCommandServlet");

        Tomcat.addServlet(ctx, "VoicePreferenceServlet", new VoicePreferenceServlet());
        ctx.addServletMappingDecoded("/api/voice/preferences", "VoicePreferenceServlet");

        Tomcat.addServlet(ctx, "ThemePreferenceServlet", new ThemePreferenceServlet());
        ctx.addServletMappingDecoded("/api/preferences/theme", "ThemePreferenceServlet");

        Tomcat.addServlet(ctx, "CalendarServlet", new CalendarServlet());
        ctx.addServletMappingDecoded("/api/calendar/*", "CalendarServlet");

        Tomcat.addServlet(ctx, "EmergencyServlet", new EmergencyServlet());
        ctx.addServletMappingDecoded("/api/emergency/*", "EmergencyServlet");

        Tomcat.addServlet(ctx, "AiChatServlet", new AiChatServlet());
        ctx.addServletMappingDecoded("/api/chatbot/*", "AiChatServlet");

        tomcat.start();

        // Background scheduler for 24h credit expiry, warning alerts, and 10-min waiting-list slot recovery
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "docslot-housekeeping");
            t.setDaemon(true);
            return t;
        });
        AppointmentDAO housekeepingDao = new AppointmentDAO();
        scheduler.scheduleAtFixedRate(() -> {
            try {
                housekeepingDao.runHousekeeping();
            } catch (Exception ignored) {
            }
        }, 15, 30, TimeUnit.SECONDS);

        System.out.println("============================================================");
        System.out.println("  MediCare - Integrated Healthcare Management System");
        System.out.println("  Webroot  : " + webappPath.toAbsolutePath());
        System.out.println("  Uploads  : " + DBConfig.getUploadDirectory());
        System.out.println("  MySQL DB : " + (DBConfig.testConnection() ? "CONNECTED" : "CHECK CONFIG/MYSQL SERVICE"));
        System.out.println("  URL      : http://localhost:" + port + "/");
        System.out.println("============================================================");

        tomcat.getServer().await();
    }

    private static Path resolveWebappDirectory() {
        Path devPath = Paths.get("src/main/webapp");
        if (Files.isDirectory(devPath)) {
            return devPath;
        }
        Path localPath = Paths.get("webapp");
        if (Files.isDirectory(localPath)) {
            return localPath;
        }
        File cwd = new File(".").getAbsoluteFile();
        throw new IllegalStateException("Cannot locate webapp directory from " + cwd);
    }
}
