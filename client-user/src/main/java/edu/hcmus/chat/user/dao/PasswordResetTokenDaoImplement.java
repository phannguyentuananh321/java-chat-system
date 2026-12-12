package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

public class PasswordResetTokenDaoImplement implements PasswordResetTokenDao {

    private static final String TOKEN_COLUMNS =
            "token_id, user_id, token_hash, requested_at, expires_at, consumed_at, attempts";

    @Override
    public void insertToken(Connection connection, int userId, String tokenHash, Instant requestedAt, Instant expiresAt) {
        String sql = "INSERT INTO password_reset_tokens (user_id, token_hash, requested_at, expires_at, attempts) "
                + "VALUES (?, ?, ?, ?, 0)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            statement.setString(2, tokenHash);
            statement.setTimestamp(3, Timestamp.from(requestedAt));
            statement.setTimestamp(4, Timestamp.from(expiresAt));
            statement.executeUpdate();
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                throw new DuplicateKeyException("Token đặt lại mật khẩu đã tồn tại", e);
            }
            throw new DataAccessException("Lỗi tạo token đặt lại mật khẩu", e);
        }
    }

    @Override
    public int countRequestsSince(Connection connection, int userId, Instant since) {
        String sql = "SELECT COUNT(*) FROM password_reset_tokens WHERE user_id = ? AND requested_at >= ?";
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
    public Optional<ResetToken> findForUpdate(Connection connection, String tokenHash) {
        String sql = "SELECT " + TOKEN_COLUMNS + " FROM password_reset_tokens WHERE token_hash = ? FOR UPDATE";
        return findOne(connection, sql, tokenHash);
    }

    @Override
    public Optional<ResetToken> findByTokenHash(String tokenHash) {
        String sql = "SELECT " + TOKEN_COLUMNS + " FROM password_reset_tokens WHERE token_hash = ?";
        try (Connection connection = DatabaseConnection.getConnection()) {
            return findOne(connection, sql, tokenHash);
        } catch (SQLException e) {
            throw new DataAccessException("Không mở được kết nối để đọc token", e);
        }
    }

    @Override
    public boolean consume(Connection connection, long tokenId, Instant now) {
        String sql = "UPDATE password_reset_tokens SET consumed_at = ? WHERE token_id = ? AND consumed_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setLong(2, tokenId);
            return statement.executeUpdate() == 1;
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi tiêu thụ token đặt lại mật khẩu", e);
        }
    }

    @Override
    public void incrementAttempts(Connection connection, long tokenId) {
        String sql = "UPDATE password_reset_tokens SET attempts = attempts + 1 WHERE token_id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, tokenId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi tăng số lần thử token", e);
        }
    }

    @Override
    public void invalidateRemaining(Connection connection, int userId, long exceptTokenId, Instant now) {
        String sql = "UPDATE password_reset_tokens SET consumed_at = ? "
                + "WHERE user_id = ? AND token_id <> ? AND consumed_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setInt(2, userId);
            statement.setLong(3, exceptTokenId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi vô hiệu hoá các token còn lại", e);
        }
    }

    @Override
    public void invalidateByTokenHash(String tokenHash, Instant now) {
        String sql = "UPDATE password_reset_tokens SET consumed_at = ? WHERE token_hash = ? AND consumed_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setString(2, tokenHash);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi vô hiệu hoá token", e);
        }
    }

    @Override
    public void deleteHistoryOlderThan(Instant threshold) {
        String sql = "DELETE FROM password_reset_tokens WHERE requested_at < ?";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(threshold));
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi dọn lịch sử token", e);
        }
    }

    private Optional<ResetToken> findOne(Connection connection, String sql, String tokenHash) {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tokenHash);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ResetToken(
                        rs.getLong("token_id"),
                        rs.getInt("user_id"),
                        rs.getString("token_hash"),
                        toInstant(rs.getTimestamp("requested_at")),
                        toInstant(rs.getTimestamp("expires_at")),
                        toInstant(rs.getTimestamp("consumed_at")),
                        rs.getInt("attempts")
                ));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đọc token đặt lại mật khẩu", e);
        }
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static boolean isUniqueViolation(SQLException e) {
        String sqlState = e.getSQLState();
        return (sqlState != null && sqlState.startsWith("23")) || e.getErrorCode() == 1062;
    }
}
