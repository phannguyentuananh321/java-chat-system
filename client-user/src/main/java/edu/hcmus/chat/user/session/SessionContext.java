package edu.hcmus.chat.user.session;

/**
 * Phiên đăng nhập hiện tại của tiến trình client.
 *
 * <p>Chỉ giữ id người dùng và id phiên; mật khẩu/token không bao giờ nằm ở đây.
 * UI đọc/ghi trên EDT, tiến trình nền chỉ đọc bản chụp qua các getter.</p>
 *
 * <p>Ngoài trạng thái đăng nhập, lớp này còn giữ cờ "phiên đã được xác minh".
 * Khi heartbeat không liên hệ được CSDL, phiên tạm thời bị đánh dấu
 * không khả dụng ({@link #isOperational()} = false) dù người dùng vẫn còn
 * đăng nhập cục bộ. Nhờ vậy các thao tác cần xác thực bị chặn trong lúc chờ
 * thử lại, thay vì tiếp tục dùng một phiên chưa được kiểm chứng.</p>
 */
public final class SessionContext {

    private static volatile Integer currentUserId;
    private static volatile Long currentSessionId;
    private static volatile String currentUsername;
    private static volatile boolean verified;

    private SessionContext() {
    }

    public static synchronized void signIn(int userId, String username, long sessionId) {
        currentUserId = userId;
        currentUsername = username;
        currentSessionId = sessionId;
        verified = true;
    }

    public static synchronized void signOut() {
        currentUserId = null;
        currentUsername = null;
        currentSessionId = null;
        verified = false;
    }

    /**
     * Chỉ đăng xuất nếu phiên hiện tại vẫn đúng là {@code sessionId}.
     *
     * <p>Dùng cho các tác vụ nền có thể hoàn thành muộn: heartbeat/revoke của
     * phiên cũ không được phép đăng xuất phiên mới vừa đăng nhập.</p>
     *
     * @return true nếu đã đăng xuất phiên khớp
     */
    public static synchronized boolean signOutIfCurrent(long sessionId) {
        if (currentSessionId == null || currentSessionId != sessionId) {
            return false;
        }
        signOut();
        return true;
    }

    /** Heartbeat không xác minh được phiên; chặn thao tác cho tới khi xác minh lại. */
    public static synchronized void markUnverifiable() {
        verified = false;
    }

    /**
     * Chỉ đánh dấu chưa xác minh nếu phiên hiện tại vẫn đúng {@code sessionId}.
     * Tránh worker của phiên cũ đánh dấu nhầm phiên mới.
     */
    public static synchronized boolean markUnverifiableIfCurrent(long sessionId) {
        if (currentSessionId == null || currentSessionId != sessionId) {
            return false;
        }
        verified = false;
        return true;
    }

    /** Heartbeat xác minh thành công; mở lại quyền thao tác. */
    public static synchronized void markVerified() {
        verified = true;
    }

    /**
     * Chỉ đánh dấu đã xác minh nếu phiên hiện tại vẫn đúng {@code sessionId}.
     * Tránh kết quả VALID của phiên cũ mở khoá nhầm phiên mới.
     */
    public static synchronized boolean markVerifiedIfCurrent(long sessionId) {
        if (currentSessionId == null || currentSessionId != sessionId) {
            return false;
        }
        verified = true;
        return true;
    }

    public static Integer currentUserId() {
        return currentUserId;
    }

    public static String currentUsername() {
        return currentUsername;
    }

    public static long currentSessionId() {
        Long sessionId = currentSessionId;
        return sessionId == null ? 0L : sessionId;
    }

    public static boolean isSignedIn() {
        return currentUserId != null && currentSessionId != null;
    }

    /**
     * Đã đăng nhập và phiên đang được xác minh. Dùng để chặn thao tác cần
     * xác thực trong giai đoạn {@code UNVERIFIABLE}.
     */
    public static synchronized boolean isOperational() {
        return isSignedIn() && verified;
    }
}
