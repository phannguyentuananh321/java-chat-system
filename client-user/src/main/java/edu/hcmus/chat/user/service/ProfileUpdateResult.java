package edu.hcmus.chat.user.service;

/**
 * Profile-update outcome.
 *
 * <p>Not a {@code boolean}: the UI must tell stale data, a vanished account
 * and database errors apart to respond correctly.</p>
 */
public enum ProfileUpdateResult {
    /** Saved (or the submitted data was identical to the existing data). */
    SUCCESS,
    /** Invalid input (blank full name, future birth date, ...). */
    INVALID_INPUT,
    /** Not signed in, so no profile can be identified. */
    NOT_AUTHENTICATED,
    /** The user no longer exists or was soft-deleted. */
    NOT_FOUND,
    /** The record was changed by another session/device. */
    STALE_DATA,
    /** Database error or an unexpected state while writing. */
    DB_ERROR,
    /** The new email already belongs to another account. */
    EMAIL_EXISTS
}
