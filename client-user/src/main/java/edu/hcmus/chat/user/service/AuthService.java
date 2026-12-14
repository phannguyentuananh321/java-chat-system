package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.session.SessionValidationResult;

import java.time.LocalDate;

/**
 * Authentication service contract for the User subsystem (Member B).
 */
public interface AuthService {

    boolean login(String username, String password);

    boolean register(String username, String password, String fullName, String email, String address, LocalDate dateOfBirth, GenderType gender);

    /**
     * Password reset: generates a random temporary password, stores its hash as pending,
     * then emails that very password to the registered address; only when
     * SMTP accepts the message is the new password activated (and old
     * sessions closed). There is no step where the user picks a new password.
     *
     * @return true if the email is valid and the temporary password was sent (or the email
     * belongs to no ACTIVE account — existence is not revealed);
     * false on rate limiting or delivery failure (the pending request is then invalidated,
     * the old password stays unchanged) or activation failure after sending.
     */
    boolean requestPasswordReset(String email);

    boolean changePassword(String username, String oldPassword, String newPassword);

    /**
     * @param currentSessionId the session in use, kept after the password change
     */
    boolean changePassword(String username, String oldPassword, String newPassword, long currentSessionId);

    LogoutResult logout();

    /**
     * Closes one specific session (used by background revocation). Clears
     * {@code SessionContext} only if {@code sessionId} is still the current session.
     */
    LogoutResult logout(long sessionId);

    /**
     * Checks session state only; does not update {@code last_seen_at}.
     * Used by heartbeats when the user is inactive.
     */
    SessionValidationResult validateSession();

    /**
     * Like {@link #validateSession()} but bound to the {@code expectedSessionId} session
     * captured when the heartbeat started. If the current session differs, returns
     * {@link SessionValidationResult#SUPERSEDED} without touching the DB/session state.
     */
    SessionValidationResult validateSession(long expectedSessionId);

    /**
     * Checks the session and updates {@code last_seen_at} if still valid.
     * Heartbeat updates last_seen only, never {@code login_at}, so the
     * 12-hour absolute timeout is never extended.
     */
    SessionValidationResult touchSession();

    /**
     * Like {@link #touchSession()} but bound to one specific session. If the
     * current session differs, returns {@link SessionValidationResult#SUPERSEDED}.
     */
    SessionValidationResult touchSession(long expectedSessionId);
}
