package edu.hcmus.chat.user.session;

import edu.hcmus.chat.common.model.UserSession;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Chính sách vòng đời phiên đăng nhập và token đặt lại mật khẩu.
 */
public final class SessionPolicy {

    /** Không hoạt động quá 30 phút thì phiên hết hạn. */
    public static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);

    /** Dù có hoạt động liên tục, phiên cũng hết hạn sau 12 giờ. */
    public static final Duration ABSOLUTE_TIMEOUT = Duration.ofHours(12);

    /** Khoảng giữa hai lần cập nhật last_seen_at. */
    public static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(60);

    /**
     * Cửa sổ hiện diện (online): phiên chỉ được coi là đang online khi
     * `last_seen_at` nằm trong khoảng này tính tới hiện tại. Đây là ngưỡng
     * hiển thị trạng thái, không phải hạn hết phiên (idle vẫn là 30 phút).
     */
    public static final Duration PRESENCE_WINDOW = Duration.ofMinutes(3);

    /** Yêu cầu đặt lại mật khẩu (mật khẩu tạm đang chờ kích hoạt) sống 15 phút. */
    public static final Duration RESET_PENDING_TTL = Duration.ofMinutes(15);

    /** Hai yêu cầu đặt lại mật khẩu cách nhau ít nhất 60 giây. */
    public static final Duration RESET_REQUEST_COOLDOWN = Duration.ofSeconds(60);

    /** Tối đa 5 yêu cầu trong một giờ. */
    public static final Duration RESET_REQUEST_WINDOW = Duration.ofHours(1);
    public static final int RESET_MAX_REQUESTS_PER_WINDOW = 5;

    /**
     * Lịch sử yêu cầu được giữ lâu hơn cửa sổ 1 giờ rất nhiều, để bộ đếm
     * rate limit luôn đọc đủ dữ liệu. Yêu cầu hết hạn kích hoạt sau 15 phút
     * nhưng dòng lịch sử vẫn còn tới 24 giờ.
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
