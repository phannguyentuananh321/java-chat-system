package edu.hcmus.chat.user.session;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Records when the user last interacted inside the application window.
 *
 * <p>Only receives this application's own AWT events (see
 * {@link SessionMonitor#registerWindow(java.awt.Window)}); activity from other
 * processes/apps never counts. This class is Swing-free for easy testing.</p>
 */
public final class SessionActivityTracker {

    private final AtomicReference<Instant> lastActivityAt = new AtomicReference<>();

    public void recordActivity(Instant now) {
        lastActivityAt.accumulateAndGet(now, (current, candidate) ->
                current == null || candidate.isAfter(current) ? candidate : current);
    }

    /**
     * @return true if there was activity <b>after</b> the {@code threshold} instant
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
