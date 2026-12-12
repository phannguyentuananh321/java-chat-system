package edu.hcmus.chat.user.session;

/**
 * Phiên đăng nhập hiện tại của tiến trình client.
 *
 * <p>Chỉ giữ id người dùng và id phiên; mật khẩu/token không bao giờ nằm ở đây.
 * UI đọc/ghi trên EDT, tiến trình nền chỉ đọc bản chụp qua các getter.</p>
 */
public final class SessionContext {

    private static volatile Integer currentUserId;
    private static volatile Long currentSessionId;
    private static volatile String currentUsername;

    private SessionContext() {
    }

    public static synchronized void signIn(int userId, String username, long sessionId) {
        currentUserId = userId;
        currentUsername = username;
        currentSessionId = sessionId;
    }

    public static synchronized void signOut() {
        currentUserId = null;
        currentUsername = null;
        currentSessionId = null;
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
}
