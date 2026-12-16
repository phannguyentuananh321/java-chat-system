package edu.hcmus.chat.user.session;

/**
 * The current login session of the client process.
 *
 * <p>Holds only the user id and session id; passwords/tokens never live here.
 * The UI reads/writes it on the EDT; background threads read snapshots via getters.</p>
 *
 * <p>Besides login state, this class keeps the "session verified" flag.
 * When the heartbeat cannot reach the database, the session is temporarily marked
 * unavailable ({@link #isOperational()} = false) even though the user is still
 * locally signed in. Verified operations stay blocked while waiting
 * to retry, instead of continuing with an unverified session.</p>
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
     * Signs out only if the current session is still exactly {@code sessionId}.
     *
     * <p>For background tasks that may finish late: a stale session's heartbeat/revoke
     * must never sign out a freshly logged-in new session.</p>
     *
     * @return true if the matching session was signed out
     */
    public static synchronized boolean signOutIfCurrent(long sessionId) {
        if (currentSessionId == null || currentSessionId != sessionId) {
            return false;
        }
        signOut();
        return true;
    }

    /** The heartbeat could not verify the session; block operations until re-verified. */
    public static synchronized void markUnverifiable() {
        verified = false;
    }

    /**
     * Marks unverified only if the current session is still {@code sessionId}.
     * Prevents a stale session's worker from marking the new session.
     */
    public static synchronized boolean markUnverifiableIfCurrent(long sessionId) {
        if (currentSessionId == null || currentSessionId != sessionId) {
            return false;
        }
        verified = false;
        return true;
    }

    /** Heartbeat verified successfully; re-enable operations. */
    public static synchronized void markVerified() {
        verified = true;
    }

    /**
     * Marks verified only if the current session is still {@code sessionId}.
     * Prevents a stale VALID result from unlocking the wrong new session.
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
     * Signed in and verified. Used to block operations that require verification
     * during the {@code UNVERIFIABLE} phase.
     */
    public static synchronized boolean isOperational() {
        return isSignedIn() && verified;
    }
}
