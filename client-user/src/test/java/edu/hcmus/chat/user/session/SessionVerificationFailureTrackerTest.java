package edu.hcmus.chat.user.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionVerificationFailureTrackerTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Duration GRACE = Duration.ofMinutes(5);

    private final SessionVerificationFailureTracker tracker = new SessionVerificationFailureTracker();

    @Test
    void failsOnlyAfterContinuousGracePeriod() {
        assertFalse(tracker.recordFailure(T0, GRACE));
        assertFalse(tracker.recordFailure(T0.plus(Duration.ofMinutes(4)).plusSeconds(59), GRACE));
        assertTrue(tracker.recordFailure(T0.plus(GRACE), GRACE));
    }

    @Test
    void successResetsTheWindow() {
        assertFalse(tracker.recordFailure(T0, GRACE));
        tracker.reset();

        assertFalse(tracker.recordFailure(T0.plus(Duration.ofMinutes(4)), GRACE));
        assertFalse(tracker.recordFailure(T0.plus(Duration.ofMinutes(8)), GRACE));
        assertTrue(tracker.recordFailure(T0.plus(Duration.ofMinutes(9)), GRACE));
    }

    @Test
    void tracksFailureStart() {
        assertFalse(tracker.isFailing());
        tracker.recordFailure(T0, GRACE);
        assertTrue(tracker.isFailing());
        assertTrue(tracker.firstFailureAt().equals(T0));
    }
}
