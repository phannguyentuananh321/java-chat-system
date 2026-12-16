package edu.hcmus.chat.user.session;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Tracks how long the session has continuously failed verification.
 *
 * <p>It does not count failures: a few seconds of flaky network and a 5-minute
 * outage must be treated differently. The clock is injected for deterministic tests.</p>
 */
public final class SessionVerificationFailureTracker {

    private Instant firstFailureAt;

    /**
     * Records one unverifiable attempt.
     *
     * @return true when the allowed grace period has been exceeded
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
