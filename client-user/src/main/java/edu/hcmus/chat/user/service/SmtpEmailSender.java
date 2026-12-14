package edu.hcmus.chat.user.service;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Properties;

/**
 * Sends the temporary password over real SMTP using Jakarta Mail.
 *
 * <p>STARTTLS upgrade is required (never falls back to plaintext if the server
 * lacks support); SSL verifies certificate/hostname by the implementation default
 * (never trust-all). Connect/send timeouts keep background threads from hanging
 * forever. Temporary and SMTP passwords are never logged.</p>
 */
public class SmtpEmailSender implements EmailSender {

    private static final int TIMEOUT_MS = 10_000;

    private final SmtpConfig config;
    private final Session session;

    public SmtpEmailSender(SmtpConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.session = Session.getInstance(properties(config), authenticator(config));
    }

    @Override
    public void sendTemporaryPassword(String email, String temporaryPassword) throws Exception {
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(config.from()));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(email));
        message.setSubject("Mật khẩu tạm thời mới của bạn", StandardCharsets.UTF_8.name());
        message.setText(
                "Mật khẩu tạm thời mới của bạn là: " + temporaryPassword + "\n\n"
                        + "Hãy đăng nhập bằng mật khẩu này và đổi mật khẩu ngay sau đó. "
                        + "Nếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này "
                        + "và đăng nhập bằng mật khẩu cũ như bình thường.\n",
                StandardCharsets.UTF_8.name());

        try (Transport transport = session.getTransport("smtp")) {
            if (config.username() != null) {
                transport.connect(config.host(), config.port(), config.username(), config.password());
            } else {
                transport.connect(config.host(), config.port(), null, null);
            }
            transport.sendMessage(message, message.getAllRecipients());
        }
    }

    private static Properties properties(SmtpConfig config) {
        Properties properties = new Properties();
        properties.put("mail.transport.protocol", "smtp");
        properties.put("mail.smtp.host", config.host());
        properties.put("mail.smtp.port", String.valueOf(config.port()));
        properties.put("mail.smtp.connectiontimeout", String.valueOf(TIMEOUT_MS));
        properties.put("mail.smtp.timeout", String.valueOf(TIMEOUT_MS));
        properties.put("mail.smtp.writetimeout", String.valueOf(TIMEOUT_MS));
        if (config.username() != null) {
            properties.put("mail.smtp.auth", "true");
        }
        switch (config.security()) {
            case STARTTLS -> {
                properties.put("mail.smtp.starttls.enable", "true");
                // Require the TLS upgrade: without server STARTTLS support the send fails;
                // passwords are never sent over a plaintext fallback connection.
                properties.put("mail.smtp.starttls.required", "true");
            }
            case SSL -> {
                properties.put("mail.smtp.ssl.enable", "true");
                properties.put("mail.smtp.ssl.checkserveridentity", "true");
            }
            case NONE -> {
                // Only for explicitly configured internal/test relay servers.
            }
        }
        return properties;
    }

    private static Authenticator authenticator(SmtpConfig config) {
        if (config.username() == null) {
            return null;
        }
        return new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(config.username(), config.password());
            }
        };
    }
}
