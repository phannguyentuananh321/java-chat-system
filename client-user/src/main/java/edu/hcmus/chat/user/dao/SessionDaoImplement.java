package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.UserSession;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * Truy cập bảng {@code user_sessions}.
 *
 * <p><b>Hợp đồng thời gian:</b> các cột {@code login_at}, {@code last_seen_at},
 * {@code logout_at} được ghi và đọc theo UTC. JDBC URL cấu hình
 * {@code serverTimezone=UTC}; khi đọc, {@link java.sql.Timestamp} được chuyển
 * tường minh qua {@link Instant} rồi mới sang {@link LocalDateTime} tại
 * {@link ZoneOffset#UTC}. Không dùng {@code Timestamp.toLocalDateTime()} hay
 * timezone mặc định của JVM, vì như vậy idle/absolute timeout sẽ sai lệch theo
 * cấu hình máy chạy client.</p>
 */
public class SessionDaoImplement implements SessionDao {

    private static final String SESSION_COLUMNS =
            "session_id, user_id, login_at, last_seen_at, logout_at";

    @Override
    public long createSession(int userId, Instant now) {
        String sql = "INSERT INTO user_sessions (user_id, login_at, last_seen_at) VALUES (?, ?, ?)";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            Timestamp timestamp = Timestamp.from(now);
            statement.setInt(1, userId);
            statement.setTimestamp(2, timestamp);
            statement.setTimestamp(3, timestamp);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new DataAccessException("Không lấy được session_id vừa tạo");
                }
                return keys.getLong(1);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi tạo phiên đăng nhập", e);
        }
    }

    @Override
    public Optional<UserSession> findById(long sessionId) {
        String sql = "SELECT " + SESSION_COLUMNS + " FROM user_sessions WHERE session_id = ?";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            try (ResultSet rs = statement.executeQuery()) {
                return readSession(rs);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đọc phiên đăng nhập", e);
        }
    }

    @Override
    public Optional<UserSession> findByIdForUpdate(Connection connection, long sessionId) {
        String sql = "SELECT " + SESSION_COLUMNS
                + " FROM user_sessions WHERE session_id = ? FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            try (ResultSet rs = statement.executeQuery()) {
                return readSession(rs);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đọc/khoá phiên đăng nhập", e);
        }
    }

    private static Optional<UserSession> readSession(ResultSet rs) throws SQLException {
        if (!rs.next()) {
            return Optional.empty();
        }
        return Optional.of(new UserSession(
                rs.getLong("session_id"),
                rs.getInt("user_id"),
                toLocalDateTime(rs.getTimestamp("login_at")),
                toLocalDateTime(rs.getTimestamp("last_seen_at")),
                toLocalDateTime(rs.getTimestamp("logout_at"))
        ));
    }

    @Override
    public int closeSession(long sessionId, Instant now) {
        String sql = "UPDATE user_sessions SET logout_at = ? WHERE session_id = ? AND logout_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setLong(2, sessionId);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đóng phiên đăng nhập", e);
        }
    }

    @Override
    public int closeAllSessions(Connection connection, int userId, Instant now) {
        String sql = "UPDATE user_sessions SET logout_at = ? WHERE user_id = ? AND logout_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setInt(2, userId);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi thu hồi toàn bộ phiên đăng nhập", e);
        }
    }

    @Override
    public int closeOtherSessions(Connection connection, int userId, long keepSessionId, Instant now) {
        String sql = "UPDATE user_sessions SET logout_at = ? "
                + "WHERE user_id = ? AND session_id <> ? AND logout_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setInt(2, userId);
            statement.setLong(3, keepSessionId);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi thu hồi các phiên đăng nhập khác", e);
        }
    }

    @Override
    public int closeAllSessions(int userId, Instant now) {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return closeAllSessions(connection, userId, now);
        } catch (SQLException e) {
            throw new DataAccessException("Không mở được kết nối để thu hồi phiên", e);
        }
    }

    @Override
    public int closeOtherSessions(int userId, long keepSessionId, Instant now) {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return closeOtherSessions(connection, userId, keepSessionId, now);
        } catch (SQLException e) {
            throw new DataAccessException("Không mở được kết nối để thu hồi phiên", e);
        }
    }

    @Override
    public void touch(long sessionId, Instant now) {
        String sql = "UPDATE user_sessions SET last_seen_at = ? WHERE session_id = ? AND logout_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setLong(2, sessionId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi cập nhật hoạt động phiên đăng nhập", e);
        }
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        // Timestamp.toLocalDateTime() dùng timezone mặc định của JVM, trong khi
        // SessionPolicy quy đổi LocalDateTime theo UTC. Nếu JVM không phải UTC
        // (ví dụ Asia/Saigon) thì phiên sẽ "trẻ" hơn thực tế nhiều giờ và các
        // mốc idle/absolute timeout bị kéo dài sai. Quy đổi tường minh tại UTC.
        return timestamp == null ? null
                : LocalDateTime.ofInstant(timestamp.toInstant(), ZoneOffset.UTC);
    }
}
