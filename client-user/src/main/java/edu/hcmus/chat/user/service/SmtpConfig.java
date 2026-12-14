package edu.hcmus.chat.user.service;

import java.util.Objects;

/**
 * SMTP connection configuration, loaded only from environment variables by
 * {@link EmailSenderFactory} — credentials never live in
 * source code or any config file committed to git.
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
