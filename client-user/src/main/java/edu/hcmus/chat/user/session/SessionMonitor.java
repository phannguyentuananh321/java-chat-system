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
 * Nhịp heartbeat giữ phiên đăng nhập và phát hiện phiên hết hạn.
 *
 * <p>Quy tắc:</p>
 * <ul>
 *   <li>Chạy trên EDT bằng {@link Timer}; mỗi tick chỉ có tối đa một lần
 *       xác minh đang chạy ({@link #inFlight}).</li>
 *   <li>Có hoạt động trong cửa sổ ứng dụng kể từ tick trước → {@code touchSession()};
 *       không có hoạt động → chỉ {@code validateSession()} để idle timeout vẫn
 *       hoạt động đúng.</li>
 *   <li>{@code VALID} mở lại quyền thao tác; {@code EXPIRED} kết thúc phiên;
 *       {@code UNVERIFIABLE} đánh dấu phiên tạm không khả dụng, và sau
 *       {@code unverifiableGrace} thì đăng xuất cục bộ + thu hồi phiên
 *       best-effort.</li>
 *   <li>Chỉ sự kiện AWT thuộc các cửa sổ đã đăng ký mới được tính là hoạt động.</li>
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
        /** Chạy trên EDT sau khi phiên đã bị xoá khỏi {@link SessionContext}. */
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
     * Đăng ký cửa sổ gốc của ứng dụng. Hoạt động trên dialog thuộc cửa sổ này
     * cũng được tính (qua chuỗi owner).
     */
    public void registerWindow(Window window) {
        if (window != null) {
            applicationWindows.add(window);
        }
    }

    /** Phải gọi trên EDT. */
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
     * Một nhịp heartbeat. Package-private để test gọi trực tiếp mà không cần
     * chờ timer thật.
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
                    // Kiểm tra lại ngay trước khi chạm service: nếu phiên đã
                    // đổi trong lúc worker chờ lịch, không làm gì cả.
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
            // Kết quả thuộc phiên cũ; không được đụng phiên hiện tại.
            stop();
            return;
        }
        if (!stillCurrent(heartbeatSessionId, result)) {
            // Worker của phiên cũ hoàn thành muộn sau logout/đăng nhập lại.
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
        // Service có thể vừa signOut đúng phiên này khi phát hiện EXPIRED,
        // nên SessionContext có thể đã trở về 0. Chỉ chấp nhận trường hợp đó
        // cho EXPIRED; nếu đã có phiên mới (khác 0) thì tuyệt đối bỏ qua.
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
            // Một luồng khác vừa đổi phiên; không báo UI của phiên mới.
            return;
        }

        if (reason == EndReason.UNVERIFIABLE && heartbeatSessionId > 0) {
            // Best-effort: đóng phiên trên CSDL để lần xác thực sau không thể
            // dùng lại phiên đã bị bỏ rơi. Không chờ kết quả trước khi báo UI.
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
