package edu.hcmus.chat.user.session;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionActivityTrackerTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private final SessionActivityTracker tracker = new SessionActivityTracker();

    @Test
    void reportsNoActivityBeforeAnyEvent() {
        assertFalse(tracker.hasActivitySince(T0));
        assertNull(tracker.lastActivityAt());
    }

    @Test
    void detectsActivityStrictlyAfterThreshold() {
        tracker.recordActivity(T0.plusSeconds(5));

        assertTrue(tracker.hasActivitySince(T0));
        assertFalse(tracker.hasActivitySince(T0.plusSeconds(5)),
                "hoạt động đúng bằng mốc phải được coi là đã xử lý");
        assertFalse(tracker.hasActivitySince(T0.plusSeconds(10)));
    }

    @Test
    void keepsMostRecentActivityWhenEventsArriveOutOfOrder() {
        tracker.recordActivity(T0.plusSeconds(10));
        tracker.recordActivity(T0.plusSeconds(3));

        assertTrue(tracker.hasActivitySince(T0.plusSeconds(9)));
    }

    @Test
    void clearRemovesActivity() {
        tracker.recordActivity(T0.plusSeconds(5));
        tracker.clear();

        assertFalse(tracker.hasActivitySince(T0));
    }
}
