package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.UserSession;

import java.sql.Connection;
import java.time.Instant;
import java.util.Optional;

/**
 * Accesses the {@code user_sessions} table.
 *
 * <p>Session-revocation operations have connection-taking overloads so they can run
 * in the same transaction as a password update.</p>
 */
public interface SessionDao {

    long createSession(int userId, Instant now);

    Optional<UserSession> findById(long sessionId);

    /**
     * Reads and locks a session inside the current transaction. Used to check that a session
     * is still valid/belongs to the user before a password change, avoiding TOCTOU with
     * concurrent logout or session revocation.
     */
    Optional<UserSession> findByIdForUpdate(Connection connection, long sessionId);

    int closeSession(long sessionId, Instant now);

    int closeAllSessions(Connection connection, int userId, Instant now);

    int closeOtherSessions(Connection connection, int userId, long keepSessionId, Instant now);

    int closeAllSessions(int userId, Instant now);

    int closeOtherSessions(int userId, long keepSessionId, Instant now);

    void touch(long sessionId, Instant now);
}
