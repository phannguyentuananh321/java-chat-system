package edu.hcmus.chat.user.dao;

/**
 * Database access error.
 *
 * <p>Reads return {@code Optional.empty()} when no record exists; connection/SQL
 * errors are wrapped in this exception. The service layer can therefore
 * tell "no data" apart from "database failure".</p>
 */
public class DataAccessException extends RuntimeException {

    public DataAccessException(String message) {
        super(message);
    }

    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
