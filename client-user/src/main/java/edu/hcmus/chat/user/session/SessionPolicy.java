package edu.hcmus.chat.user.session;

import edu.hcmus.chat.common.model.UserSession;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Login-session and password-reset-request lifecycle policy.
 */
public final class SessionPolicy {

    /** Sessions expire after 30 minutes without activity. */
    public static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);

    /** Sessions expire after 12 hours even with continuous activity. */
    public static final Duration ABSOLUTE_TIMEOUT = Duration.ofHours(12);

    /** Interval between two last_seen_at updates. */
    public static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(60);

    /**
     * Presence (online) window: a session counts as online only when
     * `last_seen_at` is within this window of now. This is a display-presence
     * threshold, not a session expiry (idle remains 30 minutes).
     */
    public static final Duration PRESENCE_WINDOW = Duration.ofMinutes(3);

    /** A password-reset request (temporary password awaiting activation) lives 15 minutes. */
    public static final Duration RESET_PENDING_TTL = Duration.ofMinutes(15);

    /** Reset requests are at least 60 seconds apart. */
    public static final Duration RESET_REQUEST_COOLDOWN = Duration.ofSeconds(60);

    /** At most 5 requests per hour. */
    public static final Duration RESET_REQUEST_WINDOW = Duration.ofHours(1);
    public static final int RESET_MAX_REQUESTS_PER_WINDOW = 5;

    /**
     * Request history is kept far longer than the 1-hour window so the
     * rate-limit count always reads complete data. Requests expire for activation after 15 minutes
     * but history rows remain for 24 hours.
     */
    public static final Duration RESET_HISTORY_RETENTION = Duration.ofHours(24);

    private SessionPolicy() {
    }

    public static boolean isExpired(UserSession session, Instant now) {
        return isIdleExpired(session, now) || isAbsoluteExpired(session, now);
    }

    public static boolean isIdleExpired(UserSession session, Instant now) {
        Instant lastSeen = toInstant(session.lastSeenAt());
        if (lastSeen == null) {
            lastSeen = toInstant(session.loginAt());
        }
        return lastSeen != null && lastSeen.plus(IDLE_TIMEOUT).isBefore(now);
    }

    public static boolean isAbsoluteExpired(UserSession session, Instant now) {
        Instant login = toInstant(session.loginAt());
        return login != null && login.plus(ABSOLUTE_TIMEOUT).isBefore(now);
    }

    private static Instant toInstant(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.toInstant(ZoneOffset.UTC);
    }
}
