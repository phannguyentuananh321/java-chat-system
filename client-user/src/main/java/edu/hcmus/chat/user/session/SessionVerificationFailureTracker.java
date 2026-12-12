package edu.hcmus.chat.user.session;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Theo dõi khoảng thời gian liên tục không xác minh được phiên.
 *
 * <p>Không đếm số lần thất bại: mất mạng chập chờn trong vài giây và mất mạng
 * 5 phút phải được đối xử khác nhau. Đồng hồ được truyền vào để test tất định.</p>
 */
public final class SessionVerificationFailureTracker {

    private Instant firstFailureAt;

    /**
     * Ghi nhận một lần không xác minh được.
     *
     * @return true khi đã vượt quá thời gian chờ cho phép
     */
    public synchronized boolean recordFailure(Instant now, Duration grace) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(grace, "grace");
        if (firstFailureAt == null) {
            firstFailureAt = now;
        }
        return !now.isBefore(firstFailureAt.plus(grace));
    }

    public synchronized void reset() {
        firstFailureAt = null;
    }

    public synchronized boolean isFailing() {
        return firstFailureAt != null;
    }

    public synchronized Instant firstFailureAt() {
        return firstFailureAt;
    }
}
