package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Transaction JDBC thật.
 *
 * <p>Quy tắc an toàn: chỉ bật lại auto-commit sau khi transaction đã
 * <b>commit hoặc rollback thành công</b>. Nếu rollback thất bại, connection
 * bị loại bỏ ngay (abort + close) mà không chạm vào auto-commit, vì
 * {@code setAutoCommit(true)} có thể khiến driver commit phần dữ liệu chưa
 * được rollback.</p>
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

        // Chỉ được bật lại auto-commit khi commit/rollback đã thành công.
        boolean safeToRestoreAutoCommit = false;
        try {
            T result;
            try {
                result = work.run(connection);
            } catch (SQLException | RuntimeException e) {
                if (!rollbackQuietly(connection, e)) {
                    // Rollback thất bại: tuyệt đối không setAutoCommit(true).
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
     * Connection có transaction chưa rollback được không còn an toàn.
     * Abort để huỷ phía server, rồi close; không bật lại auto-commit.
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
            // Transaction đã commit/rollback xong; connection sắp bị đóng.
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
