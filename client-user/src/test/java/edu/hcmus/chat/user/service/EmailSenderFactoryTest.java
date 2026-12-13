package edu.hcmus.chat.user.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailSenderFactoryTest {

    @Test
    void developmentWithoutSmtpUsesOutbox() {
        assertInstanceOf(OutboxEmailSender.class, EmailSenderFactory.create(Map.of()));
        assertInstanceOf(OutboxEmailSender.class,
                EmailSenderFactory.create(Map.of("CHAT_ENV", "development")));
    }

    @Test
    void configuredSmtpIsSelected() {
        Map<String, String> env = Map.of(
                "CHAT_SMTP_HOST", "smtp.example.com",
                "CHAT_SMTP_USERNAME", "mailer",
                "CHAT_SMTP_PASSWORD", "secret-value",
                "CHAT_SMTP_FROM", "noreply@chat.hcmus.edu.vn");

        assertInstanceOf(SmtpEmailSender.class, EmailSenderFactory.create(env));
    }

    @Test
    void productionMissingPasswordFailsFastWithoutLeakingValues() {
        Map<String, String> env = Map.of(
                "CHAT_ENV", "production",
                "CHAT_SMTP_HOST", "smtp.example.com",
                "CHAT_SMTP_USERNAME", "mailer",
                "CHAT_SMTP_FROM", "noreply@chat.hcmus.edu.vn");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> EmailSenderFactory.create(env));
        assertTrue(error.getMessage().contains("CHAT_SMTP_PASSWORD"), error.getMessage());
    }

    @Test
    void productionPlaintextSecurityIsRejected() {
        Map<String, String> env = Map.of(
                "CHAT_ENV", "production",
                "CHAT_SMTP_HOST", "smtp.example.com",
                "CHAT_SMTP_USERNAME", "mailer",
                "CHAT_SMTP_PASSWORD", "secret-value",
                "CHAT_SMTP_FROM", "noreply@chat.hcmus.edu.vn",
                "CHAT_SMTP_SECURITY", "none");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> EmailSenderFactory.create(env));
        assertTrue(error.getMessage().contains("CHAT_SMTP_SECURITY"), error.getMessage());
        assertFalse(error.getMessage().contains("secret-value"),
                "thông báo lỗi không được lộ giá trị mật khẩu SMTP");
    }

    @Test
    void invalidEnvironmentAndPortAreRejected() {
        assertThrows(IllegalStateException.class,
                () -> EmailSenderFactory.create(Map.of("CHAT_ENV", "staging")));

        Map<String, String> badPort = Map.of(
                "CHAT_ENV", "production",
                "CHAT_SMTP_HOST", "smtp.example.com",
                "CHAT_SMTP_PORT", "not-a-port",
                "CHAT_SMTP_USERNAME", "mailer",
                "CHAT_SMTP_PASSWORD", "secret-value",
                "CHAT_SMTP_FROM", "noreply@chat.hcmus.edu.vn");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> EmailSenderFactory.create(badPort));
        assertTrue(error.getMessage().contains("CHAT_SMTP_PORT"), error.getMessage());
        assertFalse(error.getMessage().contains("secret-value"));
    }
}
