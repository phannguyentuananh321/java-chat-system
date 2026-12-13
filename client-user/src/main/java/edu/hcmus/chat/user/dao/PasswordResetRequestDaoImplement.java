package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

public class PasswordResetRequestDaoImplement implements PasswordResetRequestDao {

    private static final String REQUEST_COLUMNS =
            "request_id, user_id, pending_password_hash, requested_at, expires_at, consumed_at";

    @Override
    public long insertPending(Connection connection, int userId, String pendingPasswordHash,
                              Instant requestedAt, Instant expiresAt) {
        String sql = "INSERT INTO password_reset_requests "
                + "(user_id, pending_password_hash, requested_at, expires_at) VALUES (?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setInt(1, userId);
            statement.setString(2, pendingPasswordHash);
            statement.setTimestamp(3, Timestamp.from(requestedAt));
            statement.setTimestamp(4, Timestamp.from(expiresAt));
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
                throw new DataAccessException("Không lấy được id yêu cầu đặt lại mật khẩu vừa tạo");
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi tạo yêu cầu đặt lại mật khẩu", e);
        }
    }

    @Override
    public int countRequestsSince(Connection connection, int userId, Instant since) {
        String sql = "SELECT COUNT(*) FROM password_reset_requests WHERE user_id = ? AND requested_at >= ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            statement.setTimestamp(2, Timestamp.from(since));
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đếm số yêu cầu đặt lại mật khẩu", e);
        }
    }

    @Override
    public Optional<PendingReset> findPendingForUpdate(Connection connection, long requestId) {
        String sql = "SELECT " + REQUEST_COLUMNS
                + " FROM password_reset_requests WHERE request_id = ? FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, requestId);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new PendingReset(
                        rs.getLong("request_id"),
                        rs.getInt("user_id"),
                        rs.getString("pending_password_hash"),
                        toInstant(rs.getTimestamp("requested_at")),
                        toInstant(rs.getTimestamp("expires_at")),
                        toInstant(rs.getTimestamp("consumed_at"))
                ));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đọc yêu cầu đặt lại mật khẩu", e);
        }
    }

    @Override
    public boolean consume(Connection connection, long requestId, Instant now) {
        String sql = "UPDATE password_reset_requests SET consumed_at = ? "
                + "WHERE request_id = ? AND consumed_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setLong(2, requestId);
            return statement.executeUpdate() == 1;
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi kích hoạt yêu cầu đặt lại mật khẩu", e);
        }
    }

    @Override
    public void invalidateRemaining(Connection connection, int userId, long exceptRequestId, Instant now) {
        String sql = "UPDATE password_reset_requests SET consumed_at = ? "
                + "WHERE user_id = ? AND request_id <> ? AND consumed_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setInt(2, userId);
            statement.setLong(3, exceptRequestId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi vô hiệu hoá các yêu cầu đặt lại mật khẩu còn lại", e);
        }
    }

    @Override
    public void invalidateById(long requestId, Instant now) {
        String sql = "UPDATE password_reset_requests SET consumed_at = ? "
                + "WHERE request_id = ? AND consumed_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setLong(2, requestId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi vô hiệu hoá yêu cầu đặt lại mật khẩu", e);
        }
    }

    @Override
    public void deleteHistoryOlderThan(Instant threshold) {
        String sql = "DELETE FROM password_reset_requests WHERE requested_at < ?";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(threshold));
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi dọn lịch sử đặt lại mật khẩu", e);
        }
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
