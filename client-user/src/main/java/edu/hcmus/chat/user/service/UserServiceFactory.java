package edu.hcmus.chat.user.service;

/**
 * Central service factory for the User subsystem.
 * Provides the single USE_MOCK_DATA switch between sample data (Version 1)
 * and real TCP-socket/database-backed data (Version 2) without touching the UI.
 */
public final class UserServiceFactory {

    // =========================================================================
    // 👉 THE SINGLE SWITCH:
    // true  = developing the Version 1 UI (sample data)
    // false = real TCP socket + database connection in Version 2
    // =========================================================================
    public static final boolean USE_MOCK_DATA = true;

    private static final AuthService AUTH_SERVICE = new AuthServiceImplement();
    private static final ChatService CHAT_SERVICE = new SocketChatService();
    private static final FriendService FRIEND_SERVICE = new FriendServiceImplement();
    private static final UserProfileService PROFILE_SERVICE = new UserProfileServiceImplement();
    private static final LlmService LLM_SERVICE = new GroqLlmService();

    private UserServiceFactory() {}

    public static AuthService getAuthService() {
        if (USE_MOCK_DATA) {
            return AUTH_SERVICE;
        }
        // Version 2: return new SocketAuthService();
        return AUTH_SERVICE;
    }

    public static ChatService getChatService() {
        if (USE_MOCK_DATA) {
            return CHAT_SERVICE;
        }
        // Version 2: return new SocketChatService();
        return CHAT_SERVICE;
    }

    public static FriendService getFriendService() {
        if (USE_MOCK_DATA) {
            return FRIEND_SERVICE;
        }
        // Version 2: return new SocketFriendService();
        return FRIEND_SERVICE;
    }

    public static UserProfileService getProfileService() {
        return PROFILE_SERVICE;
    }

    /**
     * Optional Groq-backed writing assistant (rubric 11.8). Safe to obtain
     * without an API key: {@link LlmService#isConfigured()} reports false and
     * the UI simply disables the AI buttons.
     */
    public static LlmService getLlmService() {
        return LLM_SERVICE;
    }
}
