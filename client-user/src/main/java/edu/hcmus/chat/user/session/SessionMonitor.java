package edu.hcmus.chat.user.session;

import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.ui.AsyncUi;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Heartbeat cadence that keeps the login session alive and detects expiry.
 *
 * <p>Rules:</p>
 * <ul>
 *   <li>Runs on the EDT via a Swing {@link Timer}; at most one verification
 *       is in flight per tick ({@link #inFlight}).</li>
 *   <li>Activity in app windows since the last tick → {@code touchSession()};
 *       no activity → {@code validateSession()} only, so idle timeout still
 * fires correctly.</li>
 *   <li>{@code VALID} re-enables operations; {@code EXPIRED} ends the session;
 *       {@code UNVERIFIABLE} marks the session temporarily unavailable, and after
 *       {@code unverifiableGrace} signs out locally and revokes the session
 *       best-effort.</li>
 *   <li>Only AWT events from registered windows count as activity.</li>
 * </ul>
 */
public final class SessionMonitor {

    private static final Logger LOGGER = Logger.getLogger(SessionMonitor.class.getName());

    private static final Duration DEFAULT_UNVERIFIABLE_GRACE = Duration.ofMinutes(5);
    private static final long ACTIVITY_MASK =
            AWTEvent.MOUSE_EVENT_MASK
                    | AWTEvent.MOUSE_MOTION_EVENT_MASK
                    | AWTEvent.MOUSE_WHEEL_EVENT_MASK
                    | AWTEvent.KEY_EVENT_MASK;

    public enum EndReason {
        EXPIRED,
        UNVERIFIABLE
    }

    public interface Listener {
        /** Runs on the EDT after the session was cleared from {@link SessionContext}. */
        void onSessionEnded(EndReason reason);
    }

    private final AuthService authService;
    private final Listener listener;
    private final SessionActivityTracker activityTracker;
    private final SessionVerificationFailureTracker failureTracker;
    private final Clock clock;
    private final int heartbeatMillis;
    private final Duration unverifiableGrace;
    private final Set<Window> applicationWindows = new HashSet<>();

    private AWTEventListener activityListener;
    private Timer timer;
    private Instant lastHeartbeatAt;
    private volatile boolean inFlight;
    private volatile boolean stopped;

    public SessionMonitor(AuthService authService, Listener listener) {
        this(authService, listener, new SessionActivityTracker(),
                new SessionVerificationFailureTracker(), Clock.systemUTC(),
                SessionPolicy.HEARTBEAT_INTERVAL, DEFAULT_UNVERIFIABLE_GRACE);
    }

    SessionMonitor(AuthService authService,
                   Listener listener,
                   SessionActivityTracker activityTracker,
                   SessionVerificationFailureTracker failureTracker,
                   Clock clock,
                   Duration heartbeatInterval,
                   Duration unverifiableGrace) {
        this.authService = Objects.requireNonNull(authService, "authService");
        this.listener = listener;
        this.activityTracker = Objects.requireNonNull(activityTracker, "activityTracker");
        this.failureTracker = Objects.requireNonNull(failureTracker, "failureTracker");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.heartbeatMillis = (int) Math.max(1,
                Math.min(Integer.MAX_VALUE, heartbeatInterval.toMillis()));
        this.unverifiableGrace = Objects.requireNonNull(unverifiableGrace, "unverifiableGrace");
        this.lastHeartbeatAt = clock.instant();
    }

    /**
     * Registers the application's root window. Activity on dialogs owned by it
     * counts too (via the owner chain).
     */
    public void registerWindow(Window window) {
        if (window != null) {
            applicationWindows.add(window);
        }
    }

    /** Must be called on the EDT. */
    public void start() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("SessionMonitor.start phải được gọi từ EDT");
        }
        if (timer != null) {
            return;
        }
        stopped = false;
        lastHeartbeatAt = clock.instant();
        installActivityListener();
        timer = new Timer(heartbeatMillis, event -> tick());
        timer.setRepeats(true);
        timer.start();
    }

    public void stop() {
        stopped = true;
        if (timer != null) {
            timer.stop();
            timer = null;
        }
        if (activityListener != null) {
            Toolkit.getDefaultToolkit().removeAWTEventListener(activityListener);
            activityListener = null;
        }
    }

    /**
     * One heartbeat tick. Package-private so tests can call it directly without
     * waiting for a real timer.
     */
    void tick() {
        if (stopped || inFlight) {
            return;
        }

        long heartbeatSessionId = SessionContext.currentSessionId();
        if (heartbeatSessionId <= 0) {
            stop();
            return;
        }

        Instant now = clock.instant();
        boolean userActive = activityTracker.hasActivitySince(lastHeartbeatAt);
        lastHeartbeatAt = now;
        inFlight = true;

        AsyncUi.runAsync(
                () -> {
                    // Re-check right before touching the service: if the session already
                    // changed while the worker waited to be scheduled, do nothing.
                    if (stopped || SessionContext.currentSessionId() != heartbeatSessionId) {
                        return SessionValidationResult.SUPERSEDED;
                    }
                    return userActive
                            ? authService.touchSession(heartbeatSessionId)
                            : authService.validateSession(heartbeatSessionId);
                },
                result -> handleResult(heartbeatSessionId, result),
                error -> handleFailure(heartbeatSessionId, error));
    }

    boolean isIdle() {
        return !inFlight;
    }

    boolean isStopped() {
        return stopped;
    }

    private void handleResult(long heartbeatSessionId, SessionValidationResult result) {
        inFlight = false;
        if (stopped) {
            return;
        }
        if (result == SessionValidationResult.SUPERSEDED) {
            // The result belongs to a stale session; never touch the current one.
            stop();
            return;
        }
        if (!stillCurrent(heartbeatSessionId, result)) {
            // A stale session's worker finished late, after logout/re-login.
            stop();
            return;
        }

        switch (result) {
            case VALID -> {
                if (!SessionContext.markVerifiedIfCurrent(heartbeatSessionId)) {
                    stop();
                    return;
                }
                failureTracker.reset();
            }
            case EXPIRED -> end(heartbeatSessionId, EndReason.EXPIRED);
            case UNVERIFIABLE -> handleUnverifiable(heartbeatSessionId);
            case SUPERSEDED -> { /* đã xử lý ở trên */ }
        }
    }

    private boolean stillCurrent(long heartbeatSessionId, SessionValidationResult result) {
        long currentSessionId = SessionContext.currentSessionId();
        if (currentSessionId == heartbeatSessionId) {
            return true;
        }
        // The service may have just signed out exactly this session on EXPIRED,
        // so SessionContext may already be 0. Accept only that case
        // for EXPIRED; if a new session exists (non-zero), always ignore.
        return result == SessionValidationResult.EXPIRED && currentSessionId == 0;
    }

    private void handleFailure(long heartbeatSessionId, Throwable error) {
        inFlight = false;
        if (stopped) {
            return;
        }
        if (SessionContext.currentSessionId() != heartbeatSessionId) {
            stop();
            return;
        }
        LOGGER.log(Level.WARNING, "Heartbeat lỗi với phiên " + heartbeatSessionId, error);
        handleUnverifiable(heartbeatSessionId);
    }

    private void handleUnverifiable(long heartbeatSessionId) {
        if (stopped) {
            return;
        }
        if (SessionContext.currentSessionId() != heartbeatSessionId) {
            stop();
            return;
        }
        if (!SessionContext.markUnverifiableIfCurrent(heartbeatSessionId)) {
            stop();
            return;
        }
        if (failureTracker.recordFailure(clock.instant(), unverifiableGrace)) {
            end(heartbeatSessionId, EndReason.UNVERIFIABLE);
        }
    }

    private void end(long heartbeatSessionId, EndReason reason) {
        if (stopped) {
            return;
        }

        long currentSessionId = SessionContext.currentSessionId();
        boolean sameSession = currentSessionId == heartbeatSessionId;
        boolean alreadyClearedByService =
                reason == EndReason.EXPIRED && currentSessionId == 0;
        if (!sameSession && !alreadyClearedByService) {
            stop();
            return;
        }

        stop();
        if (sameSession && !SessionContext.signOutIfCurrent(heartbeatSessionId)) {
            // Another thread just switched sessions; never notify the new session's UI.
            return;
        }

        if (reason == EndReason.UNVERIFIABLE && heartbeatSessionId > 0) {
            // Best-effort: close the DB session so later verification cannot
            // reuse the abandoned session. Notify the UI without waiting for it.
            AsyncUi.runAsync(() -> authService.logout(heartbeatSessionId),
                    result -> { },
                    error -> LOGGER.log(Level.WARNING,
                            "Không thu hồi được phiên " + heartbeatSessionId
                                    + " sau khi mất xác minh", error));
        }

        if (listener != null) {
            listener.onSessionEnded(reason);
        }
    }

    private void installActivityListener() {
        activityListener = event -> {
            if (isApplicationEvent(event)) {
                activityTracker.recordActivity(clock.instant());
            }
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(activityListener, ACTIVITY_MASK);
    }

    private boolean isApplicationEvent(AWTEvent event) {
        Object source = event.getSource();
        Window window;
        if (source instanceof Window sourceWindow) {
            window = sourceWindow;
        } else if (source instanceof Component component) {
            window = SwingUtilities.getWindowAncestor(component);
        } else {
            return false;
        }
        return window != null && isApplicationWindow(window);
    }

    private boolean isApplicationWindow(Window window) {
        if (!window.isDisplayable()) {
            return false;
        }
        for (Window root : applicationWindows) {
            Window current = window;
            while (current != null) {
                if (current == root) {
                    return true;
                }
                current = current.getOwner();
            }
        }
        return false;
    }
}
