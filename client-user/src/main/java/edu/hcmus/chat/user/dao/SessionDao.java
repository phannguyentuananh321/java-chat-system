package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.UserSession;

import java.sql.Connection;
import java.time.Instant;
import java.util.Optional;

/**
 * Truy cập bảng {@code user_sessions}.
 *
 * <p>Các thao tác thu hồi phiên có bản nhận {@link Connection} để chạy chung
 * transaction với việc cập nhật mật khẩu.</p>
 */
public interface SessionDao {

    long createSession(int userId, Instant now);

    Optional<UserSession> findById(long sessionId);

    /**
     * Đọc và khoá phiên trong transaction hiện tại. Dùng để kiểm tra phiên
     * còn hiệu lực/đúng chủ sở hữu trước khi đổi mật khẩu, tránh TOCTOU với
     * logout hoặc thu hồi phiên đồng thời.
     */
    Optional<UserSession> findByIdForUpdate(Connection connection, long sessionId);

    int closeSession(long sessionId, Instant now);

    int closeAllSessions(Connection connection, int userId, Instant now);

    int closeOtherSessions(Connection connection, int userId, long keepSessionId, Instant now);

    int closeAllSessions(int userId, Instant now);

    int closeOtherSessions(int userId, long keepSessionId, Instant now);

    void touch(long sessionId, Instant now);
}
