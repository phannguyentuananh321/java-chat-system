package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.time.Instant;
import java.util.Optional;

/**
 * Truy cập bảng {@code password_reset_requests}: mỗi yêu cầu khởi tạo lại
 * mật khẩu lưu BCrypt hash của mật khẩu tạm đang chờ kích hoạt cùng lịch sử
 * yêu cầu để đếm rate-limit. Bảng này vừa giữ yêu cầu đang chờ vừa là lịch
 * sử, nên dọn dẹp chỉ xoá bản ghi cũ hơn {@code RESET_HISTORY_RETENTION},
 * không xoá theo hạn kích hoạt.
 */
public interface PasswordResetRequestDao {

    /** Chèn một yêu cầu chờ kích hoạt mới và trả `request_id` sinh ra. */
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
