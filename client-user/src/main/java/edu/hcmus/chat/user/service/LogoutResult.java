package edu.hcmus.chat.user.service;

/**
 * Logout outcome.
 */
public enum LogoutResult {
    /** Session closed in the database. */
    SUCCESS,
    /**
     * Database error while closing the session. The local session is still cleared; the server session
     * will expire on its own under {@code SessionPolicy}.
     */
    LOCAL_SESSION_CLEARED_DB_ERROR
}
