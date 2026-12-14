package edu.hcmus.chat.user.dao;

/**
 * UNIQUE constraint violation (username or email).
 *
 * <p>The service layer relies on this exception instead of checking first then writing,
 * so two concurrent requests with the same email still create a single record.</p>
 */
public class DuplicateKeyException extends DataAccessException {

    public DuplicateKeyException(String message, Throwable cause) {
        super(message, cause);
    }

    public DuplicateKeyException(String message) {
        super(message);
    }
}
