package edu.hcmus.chat.user.dao;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DatabaseConnectionConfigTest {

    @Test
    void envOverridesFileAndFileOverridesDefault() {
        assertEquals("env-url", DatabaseConnection.resolveValue("file-url", "env-url", "default"));
        assertEquals("file-url", DatabaseConnection.resolveValue("file-url", null, "default"));
        assertEquals("file-url", DatabaseConnection.resolveValue("file-url", "  ", "default"));
        assertEquals("default", DatabaseConnection.resolveValue(null, null, "default"));
        assertEquals("default", DatabaseConnection.resolveValue(" ", "", "default"));
        assertEquals("", DatabaseConnection.resolveValue(null, null, ""),
                "empty password default stays empty when nothing is configured");
    }
}
