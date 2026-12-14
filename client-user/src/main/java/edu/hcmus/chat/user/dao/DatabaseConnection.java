package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class DatabaseConnection {

    private static final String DEFAULT_URL = "jdbc:mysql://localhost:3306/chat_system?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    private static final String DEFAULT_USERNAME = "root";
    private static final String DEFAULT_PASSWORD = "";

    private static final java.util.Properties FILE_PROPERTIES = loadFileProperties();

    private static final String URL = resolveValue(
            FILE_PROPERTIES.getProperty("db.url"), System.getenv("CHAT_DB_URL"), DEFAULT_URL);
    private static final String USERNAME = resolveValue(
            FILE_PROPERTIES.getProperty("db.username"), System.getenv("CHAT_DB_USERNAME"), DEFAULT_USERNAME);
    private static final String PASSWORD = resolveValue(
            FILE_PROPERTIES.getProperty("db.password"), System.getenv("CHAT_DB_PASSWORD"), DEFAULT_PASSWORD);

    /** Environment wins over config file; both win over the built-in defaults. */
    static String resolveValue(String fileValue, String envValue, String defaultValue) {
        if (envValue != null && !envValue.isBlank()) {
            return envValue.trim();
        }
        if (fileValue != null && !fileValue.isBlank()) {
            return fileValue.trim();
        }
        return defaultValue;
    }

    private static java.util.Properties loadFileProperties() {
        java.util.Properties properties = new java.util.Properties();
        String configuredPath = System.getenv("CHAT_CONFIG_FILE");
        java.nio.file.Path path = configuredPath != null && !configuredPath.isBlank()
                ? java.nio.file.Path.of(configuredPath.trim())
                : java.nio.file.Path.of("config.properties");
        if (java.nio.file.Files.isRegularFile(path)) {
            try (java.io.InputStream in = java.nio.file.Files.newInputStream(path)) {
                properties.load(in);
            } catch (java.io.IOException ignored) {
                // Unreadable config falls back to defaults (and env overrides).
            }
        }
        return properties;
    }

    private DatabaseConnection() {
        
    }

    public static Connection getConnection() throws SQLException {
        return DriverManager.getConnection(URL, USERNAME, PASSWORD);
    }
}
