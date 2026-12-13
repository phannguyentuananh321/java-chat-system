package edu.hcmus.chat.user.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Chọn {@link EmailSender} theo biến môi trường.
 *
 * <p>Quy tắc fail-closed: ở development chưa khai báo SMTP host thì dùng
 * {@link OutboxEmailSender}; một khi đã ở production, hoặc đã khai báo một
 * phần cấu hình SMTP, toàn bộ cấu hình bắt buộc phải đầy đủ và hợp lệ —
 * nếu không ném {@link IllegalStateException} nêu tên biến thiếu (không lộ
 * giá trị) thay vì âm thầm rơi về outbox hay gửi qua kết nối không mã hoá.</p>
 *
 * <p>Biến môi trường: {@code CHAT_ENV} (development|production, mặc định
 * development), {@code CHAT_SMTP_HOST}, {@code CHAT_SMTP_PORT},
 * {@code CHAT_SMTP_USERNAME}, {@code CHAT_SMTP_PASSWORD},
 * {@code CHAT_SMTP_FROM}, {@code CHAT_SMTP_SECURITY}
 * (starttls|ssl|none, mặc định starttls).</p>
 */
public final class EmailSenderFactory {

    private EmailSenderFactory() {
    }

    public static EmailSender createFromEnvironment() {
        return create(System.getenv());
    }

    static EmailSender create(Map<String, String> env) {
        String mode = value(env, "CHAT_ENV", "development").toLowerCase(Locale.ROOT);
        boolean production;
        if (mode.equals("development") || mode.equals("dev")) {
            production = false;
        } else if (mode.equals("production") || mode.equals("prod")) {
            production = true;
        } else {
            throw new IllegalStateException(
                    "CHAT_ENV không hợp lệ (phải là development hoặc production)");
        }

        String host = trimToNull(value(env, "CHAT_SMTP_HOST", ""));
        if (!production && host == null) {
            return new OutboxEmailSender();
        }

        String username = trimToNull(value(env, "CHAT_SMTP_USERNAME", ""));
        String password = value(env, "CHAT_SMTP_PASSWORD", "");
        boolean hasPassword = password != null && !password.isEmpty();
        String from = trimToNull(value(env, "CHAT_SMTP_FROM", ""));
        String securityText = value(env, "CHAT_SMTP_SECURITY", "starttls")
                .trim().toLowerCase(Locale.ROOT);

        SmtpConfig.Security security = switch (securityText) {
            case "starttls" -> SmtpConfig.Security.STARTTLS;
            case "ssl" -> SmtpConfig.Security.SSL;
            case "none" -> {
                if (production) {
                    throw new IllegalStateException(
                            "Production không cho phép SMTP không mã hoá (CHAT_SMTP_SECURITY=none)");
                }
                yield SmtpConfig.Security.NONE;
            }
            default -> throw new IllegalStateException(
                    "CHAT_SMTP_SECURITY không hợp lệ (starttls|ssl|none)");
        };

        List<String> missing = new ArrayList<>();
        if (host == null) {
            missing.add("CHAT_SMTP_HOST");
        }
        if (username == null) {
            missing.add("CHAT_SMTP_USERNAME");
        }
        if (!hasPassword) {
            missing.add("CHAT_SMTP_PASSWORD");
        }
        if (from == null) {
            missing.add("CHAT_SMTP_FROM");
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "Thiếu cấu hình SMTP bắt buộc: " + String.join(", ", missing));
        }

        int port = parsePort(value(env, "CHAT_SMTP_PORT", ""), security);
        return new SmtpEmailSender(
                new SmtpConfig(host, port, username, password, from, security));
    }

    private static int parsePort(String raw, SmtpConfig.Security security) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            return switch (security) {
                case STARTTLS -> 587;
                case SSL -> 465;
                case NONE -> 25;
            };
        }
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                throw new NumberFormatException("port out of range");
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalStateException("CHAT_SMTP_PORT không hợp lệ");
        }
    }

    private static String value(Map<String, String> env, String key, String defaultValue) {
        String value = env.get(key);
        return value == null ? defaultValue : value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
