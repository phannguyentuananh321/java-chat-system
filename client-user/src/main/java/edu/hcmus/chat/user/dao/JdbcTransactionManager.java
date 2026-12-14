package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Real JDBC transaction.
 *
 * <p>Safety rule: re-enable auto-commit only after the transaction has
 * <b>committed or rolled back successfully</b>. If rollback fails, the connection
 * is discarded immediately (abort + close) without touching auto-commit, because
 * {@code setAutoCommit(true)} could make the driver commit data that was not
 * rolled back.</p>
 */
public class JdbcTransactionManager implements TransactionManager {

    private final ConnectionFactory connectionFactory;

    public JdbcTransactionManager() {
        this(DatabaseConnection::getConnection);
    }

    public JdbcTransactionManager(ConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    @Override
    public <T> T inTransaction(TransactionWork<T> work) {
        Connection connection;
        try {
            connection = connectionFactory.open();
        } catch (SQLException e) {
            throw new DataAccessException("Không mở được transaction", e);
        }

        boolean previousAutoCommit;
        try {
            previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
        } catch (SQLException | RuntimeException e) {
            closeQuietly(connection, e);
            throw asDataAccessException("Không bắt đầu được transaction", e);
        }

        // Re-enable auto-commit only after a successful commit/rollback.
        boolean safeToRestoreAutoCommit = false;
        try {
            T result;
            try {
                result = work.run(connection);
            } catch (SQLException | RuntimeException e) {
                if (!rollbackQuietly(connection, e)) {
                    // Rollback failed: absolutely never setAutoCommit(true).
                    discardUnsafeConnection(connection, e);
                    connection = null;
                    throw new DataAccessException(
                            "Rollback thất bại; connection đã bị loại bỏ", e);
                }
                safeToRestoreAutoCommit = true;
                throw asDataAccessException(e);
            }

            try {
                connection.commit();
                safeToRestoreAutoCommit = true;
            } catch (SQLException commitError) {
                if (!rollbackQuietly(connection, commitError)) {
                    discardUnsafeConnection(connection, commitError);
                    connection = null;
                    throw new DataAccessException(
                            "Commit và rollback đều thất bại; connection đã bị loại bỏ", commitError);
                }
                safeToRestoreAutoCommit = true;
                throw new DataAccessException("Commit thất bại, đã rollback", commitError);
            }

            return result;
        } finally {
            if (connection != null) {
                if (safeToRestoreAutoCommit) {
                    restoreAutoCommitQuietly(connection, previousAutoCommit);
                }
                closeQuietly(connection, null);
            }
        }
    }

    private static boolean rollbackQuietly(Connection connection, Exception original) {
        try {
            connection.rollback();
            return true;
        } catch (SQLException rollbackError) {
            original.addSuppressed(rollbackError);
            return false;
        }
    }

    /**
     * A connection whose transaction could not be rolled back is no longer safe.
     * Abort to cancel server-side, then close; never re-enable auto-commit.
     */
    private static void discardUnsafeConnection(Connection connection, Exception original) {
        try {
            connection.abort(Runnable::run);
        } catch (SQLException | RuntimeException abortError) {
            original.addSuppressed(abortError);
        } finally {
            closeQuietly(connection, original);
        }
    }

    private static void restoreAutoCommitQuietly(Connection connection, boolean autoCommit) {
        try {
            connection.setAutoCommit(autoCommit);
        } catch (SQLException ignored) {
            // Transaction committed/rolled back; the connection is about to be closed.
        }
    }

    private static void closeQuietly(Connection connection, Exception original) {
        try {
            connection.close();
        } catch (SQLException closeError) {
            if (original != null) {
                original.addSuppressed(closeError);
            }
        }
    }

    private static DataAccessException asDataAccessException(Exception e) {
        if (e instanceof DataAccessException dataAccessException) {
            return dataAccessException;
        }
        return new DataAccessException("Transaction thất bại", e);
    }

    private static DataAccessException asDataAccessException(String message, Exception e) {
        if (e instanceof DataAccessException dataAccessException) {
            return dataAccessException;
        }
        return new DataAccessException(message, e);
    }
}
