package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.time.Instant;
import java.util.Optional;

/**
 * Accesses the {@code password_reset_requests} table: each reset request
 * stores the BCrypt hash of the temporary password awaiting activation plus request history
 * for rate-limit counting. This table holds both pending requests and history,
 * so cleanup deletes only records older than {@code RESET_HISTORY_RETENTION},
 * never by activation expiry.
 */
public interface PasswordResetRequestDao {

    /** Inserts a new pending activation request and returns its generated `request_id`. */
    long insertPending(Connection connection, int userId, String pendingPasswordHash,
                       Instant requestedAt, Instant expiresAt);

    int countRequestsSince(Connection connection, int userId, Instant since);

    Optional<PendingReset> findPendingForUpdate(Connection connection, long requestId);

    boolean consume(Connection connection, long requestId, Instant now);

    void invalidateRemaining(Connection connection, int userId, long exceptRequestId, Instant now);

    void invalidateById(long requestId, Instant now);

    void deleteHistoryOlderThan(Instant threshold);

    record PendingReset(
            long requestId,
            int userId,
            String pendingPasswordHash,
            Instant requestedAt,
            Instant expiresAt,
            Instant consumedAt
    ) {
        public boolean isConsumed() {
            return consumedAt != null;
        }
    }
}
