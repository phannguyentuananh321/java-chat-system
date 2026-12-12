package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.time.Instant;
import java.util.Optional;

/**
 * Truy cập bảng {@code password_reset_tokens}.
 *
 * <p>Bảng này vừa giữ token đang hoạt động vừa là lịch sử yêu cầu đặt lại
 * mật khẩu. Vì vậy việc dọn dẹp chỉ xoá bản ghi cũ hơn {@code RESET_HISTORY_RETENTION}
 * (mặc định 24 giờ), không xoá theo hạn 15 phút của token. Nhờ đó bộ đếm
 * "5 yêu cầu / giờ" vẫn đọc đủ lịch sử.</p>
 */
public interface PasswordResetTokenDao {

    void insertToken(Connection connection, int userId, String tokenHash, Instant requestedAt, Instant expiresAt);

    int countRequestsSince(Connection connection, int userId, Instant since);

    Optional<ResetToken> findForUpdate(Connection connection, String tokenHash);

    Optional<ResetToken> findByTokenHash(String tokenHash);

    boolean consume(Connection connection, long tokenId, Instant now);

    void incrementAttempts(Connection connection, long tokenId);

    void invalidateRemaining(Connection connection, int userId, long exceptTokenId, Instant now);

    void invalidateByTokenHash(String tokenHash, Instant now);

    void deleteHistoryOlderThan(Instant threshold);

    /**
     * Ảnh chụp một dòng token. {@code consumedAt} khác null nghĩa là token đã
     * được dùng hoặc đã bị vô hiệu hoá.
     */
    record ResetToken(
            long tokenId,
            int userId,
            String tokenHash,
            Instant requestedAt,
            Instant expiresAt,
            Instant consumedAt,
            int attempts
    ) {
        public boolean isConsumed() {
            return consumedAt != null;
        }
    }
}
