package edu.hcmus.chat.user.session;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Ghi nhận thời điểm người dùng thao tác gần nhất trong cửa sổ ứng dụng.
 *
 * <p>Chỉ nhận sự kiện AWT của chính ứng dụng (xem
 * {@link SessionMonitor#registerWindow(java.awt.Window)}), không tính hoạt
 * động của tiến trình/ứng dụng khác. Lớp này không phụ thuộc Swing nên dễ test.</p>
 */
public final class SessionActivityTracker {

    private final AtomicReference<Instant> lastActivityAt = new AtomicReference<>();

    public void recordActivity(Instant now) {
        lastActivityAt.accumulateAndGet(now, (current, candidate) ->
                current == null || candidate.isAfter(current) ? candidate : current);
    }

    /**
     * @return true nếu có hoạt động <b>sau</b> mốc {@code threshold}
     */
    public boolean hasActivitySince(Instant threshold) {
        Instant last = lastActivityAt.get();
        return last != null && last.isAfter(threshold);
    }

    public Instant lastActivityAt() {
        return lastActivityAt.get();
    }

    public void clear() {
        lastActivityAt.set(null);
    }
}
