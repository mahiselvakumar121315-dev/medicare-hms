package com.medicare.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/**
 * Centralized MySQL JDBC connection and application configuration.
 * Reads defaults from db.properties and supports environment variable overrides.
 */
public final class DBConfig {
    private static final Properties PROPS = new Properties();

    static {
        Path externalDev = Paths.get("src/main/resources/db.properties");
        Path externalLocal = Paths.get("db.properties");
        if (Files.isRegularFile(externalLocal)) {
            try (InputStream is = Files.newInputStream(externalLocal)) {
                PROPS.load(is);
            } catch (IOException e) {
                System.err.println("[DBConfig] Warning: could not load db.properties: " + e.getMessage());
            }
        } else if (Files.isRegularFile(externalDev)) {
            try (InputStream is = Files.newInputStream(externalDev)) {
                PROPS.load(is);
            } catch (IOException e) {
                System.err.println("[DBConfig] Warning: could not load src/main/resources/db.properties: " + e.getMessage());
            }
        } else {
            try (InputStream is = DBConfig.class.getClassLoader().getResourceAsStream("db.properties")) {
                if (is != null) {
                    PROPS.load(is);
                }
            } catch (IOException e) {
                System.err.println("[DBConfig] Warning: could not load classpath db.properties: " + e.getMessage());
            }
        }

        String driver = getConfig("MEDICARE_DB_DRIVER", "db.driver", "com.mysql.cj.jdbc.Driver");
        try {
            Class.forName(driver);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("MySQL JDBC driver not found: " + driver, e);
        }
    }

    private DBConfig() {}

    public static String getConfig(String envKey, String propKey, String defaultVal) {
        String env = System.getenv(envKey);
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        String sysProp = System.getProperty(propKey);
        if (sysProp != null && !sysProp.isBlank()) {
            return sysProp.trim();
        }
        String val = PROPS.getProperty(propKey);
        return (val != null && !val.isBlank()) ? val.trim() : defaultVal;
    }

    public static Connection getConnection() throws SQLException {
        String url = getConfig("MEDICARE_DB_URL", "db.url",
                "jdbc:mysql://localhost:3306/medicare_db?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        String user = getConfig("MEDICARE_DB_USER", "db.user", "root");
        String password = getConfig("MEDICARE_DB_PASSWORD", "db.password", "root");
        return DriverManager.getConnection(url, user, password);
    }

    public static int getServerPort() {
        String envMc = System.getenv("MEDICARE_PORT");
        String envPort = System.getenv("PORT");
        String val = (envMc != null && !envMc.isBlank()) ? envMc.trim()
                : (envPort != null && !envPort.isBlank()) ? envPort.trim()
                : getConfig("MEDICARE_PORT", "server.port", "8090");
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return 8090;
        }
    }

    public static int getSessionTimeoutMinutes() {
        String val = getConfig("MEDICARE_SESSION_TIMEOUT", "session.timeout.minutes", "30");
        try {
            return Integer.parseInt(val);
        } catch (NumberFormatException e) {
            return 30;
        }
    }

    public static Path getUploadDirectory() {
        String dir = getConfig("MEDICARE_UPLOAD_DIR", "upload.dir", "uploads/medical_records");
        Path path = Paths.get(dir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create upload directory: " + path, e);
        }
        return path;
    }

    public static java.time.ZoneId getAppZoneId() {
        String tz = getConfig("MEDICARE_TIMEZONE", "app.timezone", "Asia/Kolkata");
        try {
            return java.time.ZoneId.of(tz);
        } catch (Exception e) {
            return java.time.ZoneId.of("Asia/Kolkata");
        }
    }

    public static boolean testConnection() {
        try (Connection conn = getConnection()) {
            return conn != null && conn.isValid(3);
        } catch (SQLException e) {
            return false;
        }
    }
}
