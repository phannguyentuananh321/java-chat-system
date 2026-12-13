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
 * Gửi mật khẩu tạm thời qua SMTP thật bằng Jakarta Mail.
 *
 * <p>STARTTLS được yêu cầu nâng cấp TLS (không rơi về plaintext nếu server
 * không hỗ trợ); SSL xác minh chứng chỉ/hostname theo mặc định của bản cài
 * đặt (không trust-all). Có timeout kết nối/gửi để luồng nền không treo vô
 * hạn. Mật khẩu tạm thời và mật khẩu SMTP không bao giờ được ghi log.</p>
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
                // Bắt buộc nâng cấp TLS: server không hỗ trợ STARTTLS thì gửi thất bại,
                // tuyệt đối không gửi mật khẩu qua kết nối plaintext thay thế.
                properties.put("mail.smtp.starttls.required", "true");
            }
            case SSL -> {
                properties.put("mail.smtp.ssl.enable", "true");
                properties.put("mail.smtp.ssl.checkserveridentity", "true");
            }
            case NONE -> {
                // Chỉ dùng cho máy chủ chuyển tiếp nội bộ/test khi được cấu hình tường minh.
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
