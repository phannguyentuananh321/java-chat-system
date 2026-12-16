package edu.hcmus.chat.user.session;

/**
 * Result of verifying a login session against the database.
 *
 * <p>The four states are kept distinct because they are handled differently:</p>
 * <ul>
 *   <li>{@link #VALID}: the session exists, is not revoked, and hit no idle/absolute timeout.</li>
 *   <li>{@link #EXPIRED}: definitely unusable. The service closes the session
 *       in the DB if still open and clears local login state.</li>
 *   <li>{@link #UNVERIFIABLE}: the DB is unreachable, so validity is unknown.
 *       Must never count as valid; the caller must retry
 * and fail safe after a grace period.</li>
 *   <li>{@link #SUPERSEDED}: the result belongs to a session that is no longer the current
 *       one (logged out and replaced, or a late background worker).
 *       Never use it to change current state.</li>
 * </ul>
 */
public enum SessionValidationResult {
    VALID,
    EXPIRED,
    UNVERIFIABLE,
    SUPERSEDED
}
