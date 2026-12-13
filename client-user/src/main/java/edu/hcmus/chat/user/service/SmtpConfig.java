package edu.hcmus.chat.user.service;

import java.util.Objects;

/**
 * Cấu hình kết nối SMTP, chỉ được nạp từ biến môi trường bởi
 * {@link EmailSenderFactory} — thông tin đăng nhập không bao giờ nằm trong
 * source code hay file cấu hình commit lên git.
 */
public record SmtpConfig(
        String host,
        int port,
        String username,
        String password,
        String from,
        Security security
) {

    public enum Security {
        STARTTLS, SSL, NONE
    }

    public SmtpConfig {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(security, "security");
    }

    @Override
    public String toString() {
        return "SmtpConfig[host=" + host + ", port=" + port
                + ", username=" + username + ", password=****"
                + ", from=" + from + ", security=" + security + "]";
    }
}
