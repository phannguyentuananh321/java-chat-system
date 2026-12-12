package edu.hcmus.chat.user.session;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.LogoutResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class SessionMonitorTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final long SESSION_ID = 42L;
    private static final Duration GRACE = Duration.ofMinutes(5);

    private MutableClock clock;
    private FakeAuthService authService;
    private SessionActivityTracker activityTracker;
    private SessionMonitor monitor;
    private AtomicReference<SessionMonitor.EndReason> endedReason;
    private CountDownLatch endedLatch;

    @BeforeEach
    void setUp() {
        SessionContext.signOut();
        clock = new MutableClock(START);
        authService = new FakeAuthService();
        activityTracker = new SessionActivityTracker();
        endedReason = new AtomicReference<>();
        endedLatch = new CountDownLatch(1);

        monitor = new SessionMonitor(authService,
                reason -> {
                    endedReason.set(reason);
                    endedLatch.countDown();
                },
                activityTracker,
                new SessionVerificationFailureTracker(),
                clock,
                Duration.ofSeconds(60),
                GRACE);

        SessionContext.signIn(7, "alice", SESSION_ID);
    }

    @AfterEach
    void tearDown() {
        monitor.stop();
        SessionContext.signOut();
    }

    @Test
    void validHeartbeatKeepsSessionOperational() throws Exception {
        authService.enqueue(SessionValidationResult.VALID);

        tickAndWait();

        assertEquals(1, authService.validateCalls.get());
        assertEquals(0, authService.touchCalls.get());
        assertTrue(SessionContext.isOperational());
        assertFalse(monitor.isStopped());
        assertEquals(1, endedLatch.getCount());
    }

    @Test
    void userActivitySwitchesHeartbeatFromValidateToTouch() throws Exception {
        clock.advance(Duration.ofMinutes(1));
        activityTracker.recordActivity(clock.instant());
        authService.enqueue(SessionValidationResult.VALID);
        tickAndWait();

        assertEquals(1, authService.touchCalls.get());
        assertEquals(0, authService.validateCalls.get());

        clock.advance(Duration.ofMinutes(1));
        authService.enqueue(SessionValidationResult.VALID);
        tickAndWait();

        assertEquals(1, authService.touchCalls.get());
        assertEquals(1, authService.validateCalls.get());
    }

    @Test
    void expiredResultEndsSessionAndNotifiesListener() throws Exception {
        authService.enqueue(SessionValidationResult.EXPIRED);

        tick();

        assertTrue(endedLatch.await(10, TimeUnit.SECONDS));
        assertEquals(SessionMonitor.EndReason.EXPIRED, endedReason.get());
        assertFalse(SessionContext.isSignedIn());
        assertTrue(monitor.isStopped());
        assertTrue(authService.revoked.isEmpty(), "EXPIRED do service đóng phiên, không thu hồi lại");
    }

    @Test
    void unverifiableWithinGraceBlocksOperationsButKeepsLocalSession() throws Exception {
        authService.enqueue(SessionValidationResult.UNVERIFIABLE);

        tickAndWait();

        assertTrue(SessionContext.isSignedIn(), "chưa đủ 5 phút thì chưa đăng xuất");
        assertFalse(SessionContext.isOperational(), "thao tác cần xác thực phải bị chặn");
        assertEquals(1, endedLatch.getCount());
    }

    @Test
    void unverifiableAfterGraceSignsOutAndRevokesSession() throws Exception {
        authService.enqueue(SessionValidationResult.UNVERIFIABLE);
        tickAndWait();

        clock.advance(Duration.ofMinutes(4));
        authService.enqueue(SessionValidationResult.UNVERIFIABLE);
        tickAndWait();
        assertEquals(1, endedLatch.getCount(), "4 phút chưa được fail-safe");

        clock.advance(Duration.ofMinutes(1).plusSeconds(1));
        authService.enqueue(SessionValidationResult.UNVERIFIABLE);
        tick();

        assertTrue(endedLatch.await(10, TimeUnit.SECONDS));
        assertEquals(SessionMonitor.EndReason.UNVERIFIABLE, endedReason.get());
        assertFalse(SessionContext.isSignedIn());

        assertTrue(authService.revokedLatch.await(10, TimeUnit.SECONDS));
        assertEquals(List.of(SESSION_ID), authService.revoked);
    }

    @Test
    void lateValidHeartbeatDoesNotMarkNewSessionVerified() throws Exception {
        authService.enteredLatch = new CountDownLatch(1);
        authService.releaseLatch = new CountDownLatch(1);
        authService.enqueue(SessionValidationResult.VALID);

        tick();
        assertTrue(authService.enteredLatch.await(10, TimeUnit.SECONDS));

        SessionContext.signIn(8, "bob", 202L);
        SessionContext.markUnverifiable();
        authService.releaseLatch.countDown();
        waitForIdle();

        assertEquals(202L, SessionContext.currentSessionId());
        assertTrue(SessionContext.isSignedIn());
        assertFalse(SessionContext.isOperational(),
                "VALID của phiên cũ không được markVerified phiên mới");
        assertEquals(1, endedLatch.getCount());
        assertTrue(monitor.isStopped());
    }

    @Test
    void lateExpiredHeartbeatDoesNotSignOutNewSession() throws Exception {
        authService.enteredLatch = new CountDownLatch(1);
        authService.releaseLatch = new CountDownLatch(1);
        authService.enqueue(SessionValidationResult.EXPIRED);

        tick();
        assertTrue(authService.enteredLatch.await(10, TimeUnit.SECONDS));

        SessionContext.signIn(8, "bob", 202L);
        authService.releaseLatch.countDown();
        waitForIdle();

        assertEquals(202L, SessionContext.currentSessionId());
        assertTrue(SessionContext.isSignedIn());
        assertTrue(SessionContext.isOperational());
        assertEquals(1, endedLatch.getCount(),
                "EXPIRED của phiên cũ không được báo kết thúc phiên mới");
        assertTrue(monitor.isStopped());
    }

    @Test
    void stoppedMonitorDiscardsLateWorkerResult() throws Exception {
        authService.enteredLatch = new CountDownLatch(1);
        authService.releaseLatch = new CountDownLatch(1);
        authService.enqueue(SessionValidationResult.VALID);

        tick();
        assertTrue(authService.enteredLatch.await(10, TimeUnit.SECONDS));

        monitor.stop();
        SessionContext.signIn(8, "bob", 202L);
        SessionContext.markUnverifiable();
        authService.releaseLatch.countDown();
        waitForIdle();

        assertEquals(202L, SessionContext.currentSessionId());
        assertTrue(SessionContext.isSignedIn());
        assertFalse(SessionContext.isOperational(),
                "worker sau stop không được thay đổi trạng thái phiên mới");
        assertEquals(1, endedLatch.getCount());
    }

    @Test
    void validResultAfterUnverifiableReopensOperations() throws Exception {
        authService.enqueue(SessionValidationResult.UNVERIFIABLE);
        tickAndWait();
        assertFalse(SessionContext.isOperational());

        authService.enqueue(SessionValidationResult.VALID);
        tickAndWait();

        assertTrue(SessionContext.isOperational());
        assertEquals(1, endedLatch.getCount());
    }

    @Test
    void heartbeatNeverRunsInParallel() throws Exception {
        authService.enteredLatch = new CountDownLatch(1);
        authService.releaseLatch = new CountDownLatch(1);
        authService.enqueue(SessionValidationResult.VALID);

        tick();
        assertTrue(authService.enteredLatch.await(10, TimeUnit.SECONDS));

        tick();
        assertEquals(1, authService.totalCalls(), "tick thứ hai phải bị bỏ qua khi đang xác minh");

        authService.releaseLatch.countDown();
        waitForIdle();

        authService.enteredLatch = null;
        authService.releaseLatch = null;
        authService.enqueue(SessionValidationResult.VALID);
        tickAndWait();
        assertEquals(2, authService.totalCalls());
    }

    @Test
    void stoppedMonitorDoesNotHeartbeatAgain() throws Exception {
        monitor.stop();

        tick();
        Thread.sleep(50);

        assertEquals(0, authService.totalCalls());
        assertTrue(monitor.isStopped());
    }

    private void tick() throws Exception {
        SwingUtilities.invokeAndWait(monitor::tick);
    }

    private void tickAndWait() throws Exception {
        tick();
        waitForIdle();
    }

    private void waitForIdle() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!monitor.isIdle()) {
            if (System.nanoTime() > deadline) {
                fail("heartbeat không kết thúc trong thời gian chờ");
            }
            SwingUtilities.invokeAndWait(() -> { });
            Thread.sleep(5);
        }
        // handleResult đặt inFlight=false ngay khi bắt đầu xử lý, nên isIdle()
        // chưa bảo đảm done() đã xử lý xong (ví dụ đã ghi mốc thời gian thất
        // bại đầu tiên). Xả một runnable rỗng lên EDT: vì queue EDT xử lý
        // theo thứ tự, khi runnable này chạy xong thì lần xử lý trước đó cũng
        // đã hoàn tất — test chỉ được sửa đồng hồ giả sau điểm này.
        SwingUtilities.invokeAndWait(() -> { });
    }

    private static final class FakeAuthService implements AuthService {
        private final Deque<SessionValidationResult> results = new ArrayDeque<>();
        final AtomicInteger touchCalls = new AtomicInteger();
        final AtomicInteger validateCalls = new AtomicInteger();
        final List<Long> revoked = new CopyOnWriteArrayList<>();
        final CountDownLatch revokedLatch = new CountDownLatch(1);

        volatile CountDownLatch enteredLatch;
        volatile CountDownLatch releaseLatch;

        synchronized void enqueue(SessionValidationResult result) {
            results.add(result);
        }

        private synchronized SessionValidationResult next() {
            return results.isEmpty() ? SessionValidationResult.VALID : results.poll();
        }

        int totalCalls() {
            return touchCalls.get() + validateCalls.get();
        }

        @Override
        public SessionValidationResult validateSession() {
            validateCalls.incrementAndGet();
            blockIfConfigured();
            return next();
        }

        @Override
        public SessionValidationResult validateSession(long expectedSessionId) {
            // Cố ý bỏ qua expectedSessionId để mô phỏng worker cũ hoàn thành
            // muộn với kết quả đã tính cho phiên cũ.
            return validateSession();
        }

        @Override
        public SessionValidationResult touchSession() {
            touchCalls.incrementAndGet();
            blockIfConfigured();
            return next();
        }

        @Override
        public SessionValidationResult touchSession(long expectedSessionId) {
            return touchSession();
        }

        private void blockIfConfigured() {
            CountDownLatch entered = enteredLatch;
            CountDownLatch release = releaseLatch;
            if (entered != null) {
                entered.countDown();
            }
            if (release != null) {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public LogoutResult logout() {
            SessionContext.signOut();
            return LogoutResult.SUCCESS;
        }

        @Override
        public LogoutResult logout(long sessionId) {
            revoked.add(sessionId);
            revokedLatch.countDown();
            SessionContext.signOut();
            return LogoutResult.SUCCESS;
        }

        @Override
        public boolean login(String username, String password) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean register(String username, String password, String fullName, String email,
                                String address, LocalDate dateOfBirth, GenderType gender) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean requestPasswordReset(String email) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean confirmPasswordReset(String token, String newPassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean changePassword(String username, String oldPassword, String newPassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean changePassword(String username, String oldPassword, String newPassword,
                                      long currentSessionId) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant current;
        private final ZoneId zone = ZoneOffset.UTC;

        MutableClock(Instant current) {
            this.current = current;
        }

        void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId newZone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
