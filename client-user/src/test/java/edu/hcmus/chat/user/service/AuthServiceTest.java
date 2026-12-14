package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.common.model.UserSession;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DuplicateKeyException;
import edu.hcmus.chat.user.dao.PasswordResetRequestDao;
import edu.hcmus.chat.user.dao.SessionDao;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.TransactionWork;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionValidationResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AuthService unit test with in-memory fake DAOs.
 *
 * FakeTransactionManager snapshots data before each transaction and restores
 * on exception, so rollback tests verify real commit/rollback semantics
 * without a real database.
 */
class AuthServiceTest {

    private static final String OLD_PASSWORD = "password123";
    private static final String NEW_PASSWORD = "newPassword456";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private FakeStore store;
    private MutableClock clock;
    private RecordingEmailSender emailSender;
    private AuthServiceImplement service;

    @BeforeEach
    void setUp() {
        SessionContext.signOut();
        store = new FakeStore();
        clock = new MutableClock(START);
        emailSender = new RecordingEmailSender();
        String hash = BCrypt.hashpw(OLD_PASSWORD, BCrypt.gensalt(4));
        store.addUser(new User(
                1, "alice", hash, false, "Alice", "alice@example.com", "",
                LocalDate.of(2000, 1, 1), GenderType.FEMALE, AccountStatus.ACTIVE,
                UserRole.USER, null, null, LocalDateTime.now(clock), null, null));

        Fakes fakes = new Fakes(store);
        service = new AuthServiceImplement(fakes.userDao, fakes.sessionDao, fakes.resetRequestDao,
                fakes.transactionManager, emailSender, clock);
    }

    @AfterEach
    void tearDown() {
        SessionContext.signOut();
    }

    // ------------------------------------------------------------------ login

    @Test
    void loginAllowsOnlyActiveAccount() {
        assertTrue(service.login("alice", OLD_PASSWORD));

        store.usersById.put(1, withStatus(store.usersById.get(1), AccountStatus.LOCKED));
        assertFalse(service.login("alice", OLD_PASSWORD));
    }

    @Test
    void loginCreatesSessionAndStoresCurrentUser() {
        assertTrue(service.login("alice", OLD_PASSWORD));

        assertEquals(1, store.sessions.size());
        assertEquals(1, SessionContext.currentUserId());
        assertTrue(SessionContext.currentSessionId() > 0);
        assertEquals(1, store.sessions.values().iterator().next().userId);
    }

    @Test
    void loginWithUnknownUserOrWrongPasswordFails() {
        assertFalse(service.login("nobody", OLD_PASSWORD));
        assertFalse(service.login("alice", "wrong-password"));
        assertFalse(service.login("  ", OLD_PASSWORD));
        assertTrue(store.sessions.isEmpty());
    }

    // --------------------------------------------------------------- register

    @Test
    void registerRejectsDuplicateEmailFromDatabaseConstraint() {
        assertFalse(service.register("bob", OLD_PASSWORD, "Bob", "alice@example.com",
                "", LocalDate.of(2001, 2, 3), GenderType.MALE));

        assertEquals(1, store.usersById.size());
    }

    @Test
    void registerAllowsDifferentEmail() {
        assertTrue(service.register("bob", OLD_PASSWORD, "Bob", "bob@example.com",
                "", LocalDate.of(2001, 2, 3), GenderType.MALE));

        assertEquals(2, store.usersById.size());
    }

    @Test
    void registerRejectsShortPassword() {
        int usersBefore = store.usersById.size();

        assertFalse(service.register("bob2", "abc1234", "Bob", "bob2@example.com",
                "", null, GenderType.MALE));
        assertFalse(service.register("bob2", "a".repeat(73), "Bob", "bob2@example.com",
                "", null, GenderType.MALE),
                "mật khẩu vượt 72 byte UTF-8 của BCrypt cũng phải bị chặn ở Service");

        assertEquals(usersBefore, store.usersById.size(),
                "mật khẩu dưới 8 ký tự phải bị chặn ở Service trước khi lưu");
    }

    @Test
    void registerRejectsInvalidUsernameAndEmail() {
        int usersBefore = store.usersById.size();

        assertFalse(service.register("ab", OLD_PASSWORD, "Bob", "bob@example.com",
                "", null, GenderType.MALE), "username 2 ký tự");
        assertFalse(service.register("b o b", OLD_PASSWORD, "Bob", "bob@example.com",
                "", null, GenderType.MALE), "username chứa dấu cách");
        assertFalse(service.register("bob3", OLD_PASSWORD, "Bob", "bob-at-example.com",
                "", null, GenderType.MALE), "email thiếu @");
        assertFalse(service.register("bob4", OLD_PASSWORD, "Bob", "bob@localhost",
                "", null, GenderType.MALE), "email thiếu domain cấp cao");

        assertEquals(usersBefore, store.usersById.size());
    }

    @Test
    void twoConcurrentRegistrationsWithSameEmailCreateOnlyOneUser() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Boolean> first = executor.submit(() -> {
                start.await();
                return service.register("bob1", OLD_PASSWORD, "Bob 1", "shared@example.com",
                        "", null, GenderType.MALE);
            });
            Future<Boolean> second = executor.submit(() -> {
                start.await();
                return service.register("bob2", OLD_PASSWORD, "Bob 2", "shared@example.com",
                        "", null, GenderType.MALE);
            });
            start.countDown();

            boolean firstResult = first.get(5, TimeUnit.SECONDS);
            boolean secondResult = second.get(5, TimeUnit.SECONDS);
            assertTrue(firstResult ^ secondResult, "chỉ một đăng ký được tạo");
            assertEquals(2, store.usersById.size());
        } finally {
            executor.shutdownNow();
        }
    }

    // ------------------------------------------------------- request reset

    @Test
    void requestResetActivatesTemporaryPasswordAndClosesSessions() {
        long openSession = createSession(1, START);

        assertTrue(service.requestPasswordReset("alice@example.com"));

        assertNotNull(emailSender.lastTemporaryPassword);
        assertEquals("alice@example.com", emailSender.lastEmail);
        assertEquals(1, store.pendingRequests.size());
        FakePendingRequest pending = store.pendingRequests.values().iterator().next();
        assertNotEquals(emailSender.lastTemporaryPassword, pending.hash,
                "DB chỉ lưu BCrypt hash, không lưu mật khẩu tạm dạng rõ");
        assertTrue(BCrypt.checkpw(emailSender.lastTemporaryPassword, pending.hash));
        assertNotNull(pending.consumedAt, "yêu cầu chờ phải bị tiêu thụ khi kích hoạt");

        User updated = store.usersById.get(1);
        assertTrue(BCrypt.checkpw(emailSender.lastTemporaryPassword, updated.passwordHash()),
                "đăng nhập bằng mật khẩu tạm trong email phải được");
        assertFalse(BCrypt.checkpw(OLD_PASSWORD, updated.passwordHash()),
                "mật khẩu cũ không còn dùng được sau khi kích hoạt");
        assertFalse(updated.mustChangePassword(), "must_change_password giữ FALSE theo quyết định đã chốt");
        assertNotNull(store.sessions.get(openSession).logoutAt, "mọi phiên cũ phải bị đóng khi kích hoạt");
        assertTrue(service.login("alice", emailSender.lastTemporaryPassword));
    }

    @Test
    void requestResetEmailFailureInvalidatesPendingAndKeepsOldPassword() {
        String hashBefore = store.usersById.get(1).passwordHash();
        emailSender.fail = true;

        assertFalse(service.requestPasswordReset("alice@example.com"));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "email lỗi không được làm đổi mật khẩu");
        assertEquals(1, store.pendingRequests.size(), "yêu cầu chờ vẫn còn dòng lịch sử");
        assertTrue(store.pendingRequests.values().stream().allMatch(pending -> pending.consumedAt != null),
                "yêu cầu chờ phải bị vô hiệu hoá khi không gửi được email");
        assertTrue(service.login("alice", OLD_PASSWORD),
                "mật khẩu cũ vẫn đăng nhập được sau khi gửi email thất bại");
    }

    @Test
    void requestResetUnknownEmailReturnsTrueWithoutCreatingPending() {
        assertTrue(service.requestPasswordReset("nobody@example.com"),
                "email không tồn tại vẫn trả thành công giả như trước");

        assertTrue(store.pendingRequests.isEmpty());
        assertEquals(0, emailSender.sendCalls.get(), "không gửi email cho tài khoản không tồn tại");
    }

    @Test
    void requestResetRejectsSecondRequestWithinOneMinute() {
        assertTrue(service.requestPasswordReset("alice@example.com"));
        assertFalse(service.requestPasswordReset("alice@example.com"));

        assertEquals(1, store.pendingRequests.size());
    }

    @Test
    void requestResetIsLimitedToFivePerHour() {
        for (int i = 0; i < 5; i++) {
            assertTrue(service.requestPasswordReset("alice@example.com"),
                    "yêu cầu thứ " + (i + 1) + " phải được chấp nhận");
            clock.advance(Duration.ofSeconds(61));
        }

        assertFalse(service.requestPasswordReset("alice@example.com"),
                "yêu cầu thứ 6 trong một giờ phải bị chặn");
        assertEquals(5, store.pendingRequests.size());
    }

    @Test
    void requestResetIsAllowedAgainAfterWindowSlides() {
        for (int i = 0; i < 5; i++) {
            assertTrue(service.requestPasswordReset("alice@example.com"));
            clock.advance(Duration.ofSeconds(61));
        }
        assertFalse(service.requestPasswordReset("alice@example.com"));

        // Slide past the 1-hour mark of the first request
        clock.advance(Duration.ofMinutes(60));
        assertTrue(service.requestPasswordReset("alice@example.com"));
    }

    // ------------------------------------------------- temporary-password activation

    @Test
    void requestResetActivationFailureKeepsOldPasswordAndOpenSession() {
        long openSession = createSession(1, START);
        String hashBefore = store.usersById.get(1).passwordHash();
        store.failNextPasswordUpdate = true;

        assertFalse(service.requestPasswordReset("alice@example.com"),
                "gửi email thành công nhưng kích hoạt lỗi DB phải trả thất bại, không báo thành công giả");

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "transaction kích hoạt rollback nên mật khẩu cũ giữ nguyên");
        assertNull(store.sessions.get(openSession).logoutAt,
                "session không được đóng khi kích hoạt thất bại");
        assertEquals(1, store.pendingRequests.size());
        assertTrue(store.pendingRequests.values().iterator().next().consumedAt != null,
                "mật khẩu tạm đã gửi nhưng kích hoạt lỗi phải bị vô hiệu hoá, không để lại yêu cầu chờ chết");
        assertTrue(service.login("alice", OLD_PASSWORD));
        assertFalse(service.login("alice", emailSender.lastTemporaryPassword),
                "mật khẩu tạm trong email chưa được kích hoạt thì không dùng được");
    }

    @Test
    void expiredPendingDoesNotActivateAfterSlowSend() throws Exception {
        String hashBefore = store.usersById.get(1).passwordHash();
        emailSender.sendEntered = new CountDownLatch(1);
        emailSender.sendRelease = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> request = executor.submit(
                    () -> service.requestPasswordReset("alice@example.com"));
            assertTrue(emailSender.sendEntered.await(10, TimeUnit.SECONDS),
                    "yêu cầu chờ phải được tạo trước khi gửi email");

            clock.advance(Duration.ofMinutes(16));
            emailSender.sendRelease.countDown();

            assertFalse(request.get(10, TimeUnit.SECONDS),
                    "yêu cầu chờ đã hết hạn không được kích hoạt dù email gửi thành công");
        } finally {
            emailSender.sendRelease.countDown();
            executor.shutdownNow();
        }

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "mật khẩu cũ giữ nguyên khi pending hết hạn");
        assertTrue(service.login("alice", OLD_PASSWORD));
    }

    @Test
    void supersededPendingCannotActivateAfterNewerRequest() throws Exception {
        emailSender.sendEntered = new CountDownLatch(1);
        emailSender.sendRelease = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        String firstTemporaryPassword;
        try {
            Future<Boolean> firstRequest = executor.submit(
                    () -> service.requestPasswordReset("alice@example.com"));
            assertTrue(emailSender.sendEntered.await(10, TimeUnit.SECONDS),
                    "yêu cầu đầu phải tạo pending rồi chặn ở bước gửi");
            firstTemporaryPassword = emailSender.sentPasswords.get(0);

            // Past the 60-second cooldown: a second request creates a new pending one, invalidating
            // the first and activating immediately (the sender blocks only the first call).
            clock.advance(Duration.ofSeconds(61));
            assertTrue(service.requestPasswordReset("alice@example.com"));
            String secondTemporaryPassword = emailSender.sentPasswords.get(1);

            emailSender.sendRelease.countDown();
            assertFalse(firstRequest.get(10, TimeUnit.SECONDS),
                    "pending cũ đã bị thay thế không được kích hoạt muộn");

            assertTrue(BCrypt.checkpw(secondTemporaryPassword, store.usersById.get(1).passwordHash()),
                    "mật khẩu đang hiệu lực phải là của yêu cầu mới nhất");
            assertFalse(BCrypt.checkpw(firstTemporaryPassword, store.usersById.get(1).passwordHash()));
            assertTrue(store.pendingRequests.values().stream().allMatch(p -> p.consumedAt != null),
                    "cả hai pending đều đã kết thúc (một bị thay thế, một được kích hoạt)");
        } finally {
            emailSender.sendRelease.countDown();
            executor.shutdownNow();
        }
    }

    // ------------------------------------------------------ change password

    @Test
    void changePasswordUpdatesHashAndClosesOtherSessions() {
        long currentSession = createSession(1, START);
        long otherSession = createSession(1, START);

        assertTrue(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD, currentSession));

        assertTrue(BCrypt.checkpw(NEW_PASSWORD, store.usersById.get(1).passwordHash()));
        assertNull(store.sessions.get(currentSession).logoutAt, "giữ phiên hiện tại");
        assertNotNull(store.sessions.get(otherSession).logoutAt, "đóng phiên khác");
    }

    @Test
    void changePasswordKeepsOtherSessionsWhenPasswordUpdateFails() {
        long currentSession = createSession(1, START);
        long otherSession = createSession(1, START);
        String hashBefore = store.usersById.get(1).passwordHash();
        store.failNextPasswordUpdate = true;

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD, currentSession));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash());
        assertNull(store.sessions.get(otherSession).logoutAt,
                "không được thu hồi phiên khác khi cập nhật mật khẩu thất bại");
    }

    @Test
    void changePasswordRollsBackPasswordWhenSessionRevocationFails() {
        long currentSession = createSession(1, START);
        long otherSession = createSession(1, START);
        String hashBefore = store.usersById.get(1).passwordHash();
        store.failNextCloseSessions = true;

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD, currentSession));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "mật khẩu phải rollback khi thu hồi phiên lỗi");
        assertNull(store.sessions.get(otherSession).logoutAt);
    }

    @Test
    void changePasswordRejectsWrongOldPassword() {
        long currentSession = createSession(1, START);
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", "wrong", NEW_PASSWORD, currentSession));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash());
    }

    @Test
    void changePasswordRejectsShortNewPassword() {
        long currentSession = createSession(1, START);
        long otherSession = createSession(1, START);
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", OLD_PASSWORD, "abc1234", currentSession));
        assertFalse(service.changePassword("alice", OLD_PASSWORD, "a".repeat(73), currentSession),
                "mật khẩu mới vượt 72 byte UTF-8 của BCrypt cũng bị chặn ở Service");

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "mật khẩu mới dưới 8 ký tự phải bị chặn ở Service");
        assertNull(store.sessions.get(otherSession).logoutAt,
                "phiên khác không được thu hồi khi đổi mật khẩu bị từ chối");
    }

    @Test
    void changePasswordRejectsUnverifiedSession() {
        long session = createSession(1, START);
        SessionContext.signIn(1, "alice", session);
        SessionContext.markUnverifiable();
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "phiên chưa xác minh không được đổi mật khẩu");
    }

    @Test
    void changePasswordThreeArgKeepsCurrentSessionAndClosesOthers() {
        long currentSession = createSession(1, START);
        long otherSession = createSession(1, START);
        SessionContext.signIn(1, "alice", currentSession);

        assertTrue(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD));

        assertTrue(BCrypt.checkpw(NEW_PASSWORD, store.usersById.get(1).passwordHash()));
        assertNull(store.sessions.get(currentSession).logoutAt, "giữ phiên hiện tại");
        assertNotNull(store.sessions.get(otherSession).logoutAt, "đóng phiên khác");
        assertEquals(1, store.findForUpdateCalls,
                "phiên phải được đọc/khoá bên trong transaction");
    }

    @Test
    void changePasswordRejectsExpiredCurrentSession() {
        long session = createSession(1, START);
        SessionContext.signIn(1, "alice", session);
        clock.advance(Duration.ofMinutes(31));
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "phiên idle timeout không được đổi mật khẩu");
    }

    @Test
    void changePasswordRejectsRevokedCurrentSession() {
        long session = createSession(1, START);
        SessionContext.signIn(1, "alice", session);
        store.sessions.get(session).logoutAt = START;
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "phiên đã bị thu hồi không được đổi mật khẩu");
    }

    @Test
    void changePasswordRejectsMissingCurrentSession() {
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD, 0));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "không được đổi mật khẩu khi không có phiên hiện tại");
    }

    @Test
    void changePasswordRejectsUsernameThatIsNotTheCurrentAccount() {
        addUser(2, "bob");
        long session = createSession(1, START);
        SessionContext.signIn(1, "alice", session);
        String bobHashBefore = store.usersById.get(2).passwordHash();

        assertFalse(service.changePassword("bob", OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(bobHashBefore, store.usersById.get(2).passwordHash(),
                "không được đổi mật khẩu của tài khoản khác");
        assertTrue(BCrypt.checkpw(OLD_PASSWORD, store.usersById.get(1).passwordHash()));
    }

    @Test
    void changePasswordRejectsSessionBelongingToAnotherUser() {
        addUser(2, "bob");
        long sessionOfBob = createSession(2, START);
        SessionContext.signIn(1, "alice", sessionOfBob);
        String aliceHashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.changePassword("alice", OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(aliceHashBefore, store.usersById.get(1).passwordHash(),
                "session_id không khớp user_id thì phải từ chối");
    }

    // --------------------------------------------------------------- logout

    @Test
    void logoutClosesSessionAndClearsLocalState() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);

        assertEquals(LogoutResult.SUCCESS, service.logout());

        assertNotNull(store.sessions.get(sessionId).logoutAt);
        assertFalse(SessionContext.isSignedIn());
    }

    @Test
    void logoutClearsLocalSessionWhenDatabaseFails() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);
        store.failNextCloseSession = true;

        assertEquals(LogoutResult.LOCAL_SESSION_CLEARED_DB_ERROR, service.logout());

        assertFalse(SessionContext.isSignedIn());
        assertNull(store.sessions.get(sessionId).logoutAt);
    }

    @Test
    void logoutBySessionIdDoesNotClearANewerLocalSession() {
        long oldSession = createSession(1, START);
        long newSession = createSession(1, START.plusSeconds(5));
        SessionContext.signIn(1, "alice", newSession);

        assertEquals(LogoutResult.SUCCESS, service.logout(oldSession));

        assertTrue(SessionContext.isSignedIn(), "thu hồi phiên cũ không được đăng xuất phiên mới");
        assertEquals(newSession, SessionContext.currentSessionId());
        assertNotNull(store.sessions.get(oldSession).logoutAt);
        assertNull(store.sessions.get(newSession).logoutAt);
    }

    @Test
    void touchSessionClosesExpiredSession() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);

        clock.advance(Duration.ofMinutes(31));

        assertEquals(SessionValidationResult.EXPIRED, service.touchSession());
        assertFalse(SessionContext.isSignedIn());
        assertNotNull(store.sessions.get(sessionId).logoutAt);
        assertEquals(0, store.touchCalls, "phiên hết hạn không được touch");
    }

    @Test
    void touchSessionUpdatesLastSeenWhenActive() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);

        clock.advance(Duration.ofMinutes(10));

        assertEquals(SessionValidationResult.VALID, service.touchSession());
        assertEquals(clock.instant(), store.sessions.get(sessionId).lastSeenAt);
        assertEquals(1, store.touchCalls);
    }

    @Test
    void validateSessionChecksWithoutTouchingLastSeen() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);

        clock.advance(Duration.ofMinutes(10));

        assertEquals(SessionValidationResult.VALID, service.validateSession());
        assertEquals(START, store.sessions.get(sessionId).lastSeenAt);
        assertEquals(0, store.touchCalls);
    }

    @Test
    void validateSessionClosesExpiredSessionAndSignsOut() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);

        clock.advance(Duration.ofMinutes(31));

        assertEquals(SessionValidationResult.EXPIRED, service.validateSession());
        assertNotNull(store.sessions.get(sessionId).logoutAt, "EXPIRED phải đóng phiên trong CSDL");
        assertFalse(SessionContext.isSignedIn());
    }

    @Test
    void heartbeatCannotExtendAbsoluteLifetime() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);
        FakeSession session = store.sessions.get(sessionId);

        clock.advance(Duration.ofHours(11).plusMinutes(59));
        session.lastSeenAt = clock.instant();

        clock.advance(Duration.ofMinutes(2));

        assertEquals(SessionValidationResult.EXPIRED, service.validateSession(),
                "login_at + 12h phải thắng last_seen_at");
        assertNotNull(session.logoutAt);
    }

    @Test
    void expiredOrRevokedSessionCannotBeRevalidated() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);
        store.sessions.get(sessionId).logoutAt = START;

        assertEquals(SessionValidationResult.EXPIRED, service.validateSession());
        assertFalse(SessionContext.isSignedIn());
        assertEquals(SessionValidationResult.EXPIRED, service.touchSession());
    }

    @Test
    void databaseFailureIsUnverifiableAndKeepsLocalSession() {
        long sessionId = createSession(1, START);
        SessionContext.signIn(1, "alice", sessionId);
        store.failNextFindSession = true;

        assertEquals(SessionValidationResult.UNVERIFIABLE, service.touchSession());
        assertTrue(SessionContext.isSignedIn(), "lỗi tạm thời chưa được đá người dùng ra");
        assertNull(store.sessions.get(sessionId).logoutAt);
    }

    @Test
    void sessionValidationRequiresSignedInState() {
        SessionContext.signOut();

        assertEquals(SessionValidationResult.EXPIRED, service.validateSession());
        assertEquals(SessionValidationResult.EXPIRED, service.touchSession());
    }

    // ------------------------------------------- heartbeat / superseded sessions

    @Test
    void staleSessionIdIsSupersededWithoutTouchingNewSession() {
        long oldSession = createSession(1, START);
        long newSession = createSession(1, START);
        SessionContext.signIn(1, "alice", newSession);

        assertEquals(SessionValidationResult.SUPERSEDED, service.validateSession(oldSession));
        assertEquals(SessionValidationResult.SUPERSEDED, service.touchSession(oldSession));

        assertTrue(SessionContext.isSignedIn());
        assertEquals(1, SessionContext.currentUserId().intValue());
        assertEquals(newSession, SessionContext.currentSessionId());
        assertNull(store.sessions.get(oldSession).logoutAt,
                "heartbeat cũ không được đóng phiên cũ lẫn phiên mới");
        assertEquals(0, store.touchCalls);
    }

    @Test
    void expiredCheckCannotSignOutNewSessionThatAppearsMidFlight() {
        long oldSession = createSession(1, START);
        long newSession = createSession(1, START);
        SessionContext.signIn(1, "alice", oldSession);
        store.onFindSession = () -> SessionContext.signIn(1, "alice", newSession);
        clock.advance(Duration.ofMinutes(31));

        assertEquals(SessionValidationResult.EXPIRED, service.validateSession(oldSession));

        assertTrue(SessionContext.isSignedIn(), "EXPIRED của phiên cũ không được signOut phiên mới");
        assertEquals(1, SessionContext.currentUserId().intValue());
        assertEquals(newSession, SessionContext.currentSessionId());
        assertNotNull(store.sessions.get(oldSession).logoutAt, "phiên cũ vẫn phải bị đóng");
        assertNull(store.sessions.get(newSession).logoutAt);
    }

    // -------------------------------------------------------------- helpers

    private long createSession(int userId, Instant loginAt) {
        FakeSession session = new FakeSession(store.nextSessionId++, userId, loginAt, loginAt, null);
        store.sessions.put(session.id, session);
        return session.id;
    }

    private void addUser(int userId, String username) {
        String hash = BCrypt.hashpw(OLD_PASSWORD, BCrypt.gensalt(4));
        store.addUser(new User(userId, username, hash, false, username,
                username + "@example.com", "", LocalDate.of(2000, 1, 1),
                GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER,
                null, null, LocalDateTime.now(clock), null, null));
    }

    private static User withStatus(User user, AccountStatus status) {
        return new User(user.userId(), user.username(), user.passwordHash(), user.mustChangePassword(),
                user.fullName(), user.email(), user.address(), user.dateOfBirth(), user.gender(),
                status, user.role(), user.publicKey(), user.encryptedPrivateKey(), user.createdAt(),
                user.updatedAt(), user.deletedAt());
    }

    // ------------------------------------------------------------- fakes

    private static final class Fakes {
        final FakeUserDao userDao;
        final FakeSessionDao sessionDao;
        final FakePasswordResetRequestDao resetRequestDao;
        final FakeTransactionManager transactionManager;

        Fakes(FakeStore store) {
            this.userDao = new FakeUserDao(store);
            this.sessionDao = new FakeSessionDao(store);
            this.resetRequestDao = new FakePasswordResetRequestDao(store);
            this.transactionManager = new FakeTransactionManager(store);
        }
    }

    private static final class FakeStore {
        int nextUserId = 1;
        long nextSessionId = 1;
        long nextRequestId = 1;
        final Map<Integer, User> usersById = new LinkedHashMap<>();
        final Map<String, Integer> userIdByUsername = new HashMap<>();
        final Map<String, Integer> userIdByEmail = new HashMap<>();
        final Map<Long, FakeSession> sessions = new LinkedHashMap<>();
        final Map<Long, FakePendingRequest> pendingRequests = new LinkedHashMap<>();

        // fault switches used by tests only, kept out of snapshots
        boolean failNextPasswordUpdate;
        boolean failNextCloseSessions;
        boolean failNextCloseSession;
        boolean failNextFindSession;
        Runnable onFindSession;
        boolean transactionActive;
        int touchCalls;
        int findForUpdateCalls;

        void addUser(User user) {
            usersById.put(user.userId(), user);
            userIdByUsername.put(user.username(), user.userId());
            userIdByEmail.put(user.email(), user.userId());
            nextUserId = Math.max(nextUserId, user.userId() + 1);
        }

        FakeStore snapshot() {
            FakeStore copy = new FakeStore();
            copy.nextUserId = nextUserId;
            copy.nextSessionId = nextSessionId;
            copy.nextRequestId = nextRequestId;
            copy.usersById.putAll(usersById);
            copy.userIdByUsername.putAll(userIdByUsername);
            copy.userIdByEmail.putAll(userIdByEmail);
            for (FakeSession session : sessions.values()) {
                copy.sessions.put(session.id, new FakeSession(session.id, session.userId,
                        session.loginAt, session.lastSeenAt, session.logoutAt));
            }
            for (FakePendingRequest pending : pendingRequests.values()) {
                copy.pendingRequests.put(pending.id, new FakePendingRequest(pending.id, pending.userId,
                        pending.hash, pending.requestedAt, pending.expiresAt, pending.consumedAt));
            }
            return copy;
        }

        void restore(FakeStore snapshot) {
            nextUserId = snapshot.nextUserId;
            nextSessionId = snapshot.nextSessionId;
            nextRequestId = snapshot.nextRequestId;
            usersById.clear();
            usersById.putAll(snapshot.usersById);
            userIdByUsername.clear();
            userIdByUsername.putAll(snapshot.userIdByUsername);
            userIdByEmail.clear();
            userIdByEmail.putAll(snapshot.userIdByEmail);
            sessions.clear();
            for (FakeSession session : snapshot.sessions.values()) {
                sessions.put(session.id, new FakeSession(session.id, session.userId,
                        session.loginAt, session.lastSeenAt, session.logoutAt));
            }
            pendingRequests.clear();
            for (FakePendingRequest pending : snapshot.pendingRequests.values()) {
                pendingRequests.put(pending.id, new FakePendingRequest(pending.id, pending.userId,
                        pending.hash, pending.requestedAt, pending.expiresAt, pending.consumedAt));
            }
        }
    }

    private static final class FakeSession {
        final long id;
        final int userId;
        final Instant loginAt;
        Instant lastSeenAt;
        Instant logoutAt;

        FakeSession(long id, int userId, Instant loginAt, Instant lastSeenAt, Instant logoutAt) {
            this.id = id;
            this.userId = userId;
            this.loginAt = loginAt;
            this.lastSeenAt = lastSeenAt;
            this.logoutAt = logoutAt;
        }
    }

    private static final class FakePendingRequest {
        final long id;
        final int userId;
        final String hash;
        final Instant requestedAt;
        final Instant expiresAt;
        Instant consumedAt;

        FakePendingRequest(long id, int userId, String hash, Instant requestedAt, Instant expiresAt,
                           Instant consumedAt) {
            this.id = id;
            this.userId = userId;
            this.hash = hash;
            this.requestedAt = requestedAt;
            this.expiresAt = expiresAt;
            this.consumedAt = consumedAt;
        }
    }

    private static final class FakeUserDao implements UserDao {
        private final FakeStore store;

        FakeUserDao(FakeStore store) {
            this.store = store;
        }

        @Override
        public Optional<User> findByUsername(String username) {
            Integer id = store.userIdByUsername.get(username);
            return id == null ? Optional.empty() : Optional.of(store.usersById.get(id));
        }

        @Override
        public Optional<User> findByEmail(String email) {
            Integer id = store.userIdByEmail.get(email);
            return id == null ? Optional.empty() : Optional.of(store.usersById.get(id));
        }

        @Override
        public Optional<User> findByUsernameForUpdate(Connection connection, String username) {
            return findByUsername(username);
        }

        @Override
        public Optional<User> findByIdForUpdate(Connection connection, int userId) {
            return Optional.ofNullable(store.usersById.get(userId));
        }

        @Override
        public synchronized void insertUser(User user, String passwordHash) {
            if (store.userIdByUsername.containsKey(user.username())
                    || store.userIdByEmail.containsKey(user.email())) {
                throw new DuplicateKeyException("trùng username hoặc email", null);
            }
            int id = store.nextUserId++;
            User stored = new User(id, user.username(), passwordHash, false, user.fullName(),
                    user.email(), user.address(), user.dateOfBirth(), user.gender(),
                    AccountStatus.ACTIVE, UserRole.USER, null, null, LocalDateTime.now(ZoneOffset.UTC),
                    null, null);
            store.addUser(stored);
        }

        @Override
        public Optional<UserProfile> findProfileById(int userId) {
            return findProfileByIdForUpdate(null, userId);
        }

        @Override
        public Optional<UserProfile> findProfileByIdForUpdate(Connection connection, int userId) {
            User user = store.usersById.get(userId);
            if (user == null) {
                return Optional.empty();
            }
            return Optional.of(new UserProfile(user.userId(), user.username(), user.fullName(),
                    user.email(), user.address(), user.dateOfBirth(), user.gender(), 0));
        }

        @Override
        public int updateProfile(Connection connection, int userId, String fullName, String email, String address,
                                 LocalDate dateOfBirth, GenderType gender, int expectedVersion) {
            throw new UnsupportedOperationException("AuthServiceTest không kiểm thử hồ sơ");
        }

        @Override
        public int updatePasswordByUserId(Connection connection, int userId, String passwordHash,
                                          boolean mustChangePassword) {
            if (store.failNextPasswordUpdate) {
                store.failNextPasswordUpdate = false;
                throw new DataAccessException("CSDL lỗi khi cập nhật mật khẩu");
            }
            User user = store.usersById.get(userId);
            if (user == null) {
                return 0;
            }
            store.usersById.put(userId, new User(user.userId(), user.username(), passwordHash,
                    mustChangePassword, user.fullName(), user.email(), user.address(),
                    user.dateOfBirth(), user.gender(), user.accountStatus(), user.role(),
                    user.publicKey(), user.encryptedPrivateKey(), user.createdAt(),
                    user.updatedAt(), user.deletedAt()));
            return 1;
        }

        @Override
        public int updatePasswordByUserId(int userId, String passwordHash, boolean mustChangePassword) {
            return updatePasswordByUserId(null, userId, passwordHash, mustChangePassword);
        }

        @Override
        public int updateUserKeys(int userId, String publicKey, String encryptedPrivateKey) {
            User user = store.usersById.get(userId);
            if (user == null) {
                return 0;
            }
            store.usersById.put(userId, new User(user.userId(), user.username(), user.passwordHash(),
                    user.mustChangePassword(), user.fullName(), user.email(), user.address(),
                    user.dateOfBirth(), user.gender(), user.accountStatus(), user.role(),
                    publicKey, encryptedPrivateKey, user.createdAt(), user.updatedAt(), user.deletedAt()));
            return 1;
        }

        @Override
        public int updateEncryptedPrivateKey(Connection connection, int userId, String encryptedPrivateKey) {
            User user = store.usersById.get(userId);
            if (user == null) {
                return 0;
            }
            store.usersById.put(userId, new User(user.userId(), user.username(), user.passwordHash(),
                    user.mustChangePassword(), user.fullName(), user.email(), user.address(),
                    user.dateOfBirth(), user.gender(), user.accountStatus(), user.role(),
                    user.publicKey(), encryptedPrivateKey, user.createdAt(), user.updatedAt(), user.deletedAt()));
            return 1;
        }
    }

    private static final class FakeSessionDao implements SessionDao {
        private final FakeStore store;

        FakeSessionDao(FakeStore store) {
            this.store = store;
        }

        @Override
        public long createSession(int userId, Instant now) {
            long id = store.nextSessionId++;
            store.sessions.put(id, new FakeSession(id, userId, now, now, null));
            return id;
        }

        @Override
        public Optional<UserSession> findById(long sessionId) {
            if (store.failNextFindSession) {
                store.failNextFindSession = false;
                throw new DataAccessException("CSDL lỗi khi đọc phiên");
            }
            if (store.onFindSession != null) {
                store.onFindSession.run();
            }
            FakeSession session = store.sessions.get(sessionId);
            if (session == null) {
                return Optional.empty();
            }
            return Optional.of(new UserSession(session.id, session.userId,
                    LocalDateTime.ofInstant(session.loginAt, ZoneOffset.UTC),
                    LocalDateTime.ofInstant(session.lastSeenAt, ZoneOffset.UTC),
                    session.logoutAt == null ? null : LocalDateTime.ofInstant(session.logoutAt, ZoneOffset.UTC)));
        }

        @Override
        public Optional<UserSession> findByIdForUpdate(Connection connection, long sessionId) {
            if (!store.transactionActive) {
                throw new AssertionError("findByIdForUpdate phải chạy trong transaction");
            }
            store.findForUpdateCalls++;
            return findById(sessionId);
        }

        @Override
        public int closeSession(long sessionId, Instant now) {
            if (store.failNextCloseSession) {
                store.failNextCloseSession = false;
                throw new DataAccessException("CSDL lỗi khi đóng phiên");
            }
            FakeSession session = store.sessions.get(sessionId);
            if (session == null || session.logoutAt != null) {
                return 0;
            }
            session.logoutAt = now;
            return 1;
        }

        @Override
        public int closeAllSessions(Connection connection, int userId, Instant now) {
            if (store.failNextCloseSessions) {
                store.failNextCloseSessions = false;
                throw new DataAccessException("CSDL lỗi khi thu hồi phiên");
            }
            int closed = 0;
            for (FakeSession session : store.sessions.values()) {
                if (session.userId == userId && session.logoutAt == null) {
                    session.logoutAt = now;
                    closed++;
                }
            }
            return closed;
        }

        @Override
        public int closeOtherSessions(Connection connection, int userId, long keepSessionId, Instant now) {
            if (store.failNextCloseSessions) {
                store.failNextCloseSessions = false;
                throw new DataAccessException("CSDL lỗi khi thu hồi phiên");
            }
            int closed = 0;
            for (FakeSession session : store.sessions.values()) {
                if (session.userId == userId && session.id != keepSessionId && session.logoutAt == null) {
                    session.logoutAt = now;
                    closed++;
                }
            }
            return closed;
        }

        @Override
        public int closeAllSessions(int userId, Instant now) {
            return closeAllSessions(null, userId, now);
        }

        @Override
        public int closeOtherSessions(int userId, long keepSessionId, Instant now) {
            return closeOtherSessions(null, userId, keepSessionId, now);
        }

        @Override
        public void touch(long sessionId, Instant now) {
            store.touchCalls++;
            FakeSession session = store.sessions.get(sessionId);
            if (session != null && session.logoutAt == null) {
                session.lastSeenAt = now;
            }
        }
    }

    private static final class FakePasswordResetRequestDao implements PasswordResetRequestDao {
        private final FakeStore store;

        FakePasswordResetRequestDao(FakeStore store) {
            this.store = store;
        }

        @Override
        public long insertPending(Connection connection, int userId, String pendingPasswordHash,
                                  Instant requestedAt, Instant expiresAt) {
            long id = store.nextRequestId++;
            store.pendingRequests.put(id,
                    new FakePendingRequest(id, userId, pendingPasswordHash, requestedAt, expiresAt, null));
            return id;
        }

        @Override
        public int countRequestsSince(Connection connection, int userId, Instant since) {
            int count = 0;
            for (FakePendingRequest pending : store.pendingRequests.values()) {
                if (pending.userId == userId && !pending.requestedAt.isBefore(since)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public Optional<PendingReset> findPendingForUpdate(Connection connection, long requestId) {
            FakePendingRequest pending = store.pendingRequests.get(requestId);
            if (pending == null) {
                return Optional.empty();
            }
            return Optional.of(new PendingReset(pending.id, pending.userId, pending.hash,
                    pending.requestedAt, pending.expiresAt, pending.consumedAt));
        }

        @Override
        public synchronized boolean consume(Connection connection, long requestId, Instant now) {
            FakePendingRequest pending = store.pendingRequests.get(requestId);
            if (pending == null || pending.consumedAt != null) {
                return false;
            }
            pending.consumedAt = now;
            return true;
        }

        @Override
        public void invalidateRemaining(Connection connection, int userId, long exceptRequestId, Instant now) {
            for (FakePendingRequest pending : store.pendingRequests.values()) {
                if (pending.userId == userId && pending.id != exceptRequestId && pending.consumedAt == null) {
                    pending.consumedAt = now;
                }
            }
        }

        @Override
        public void invalidateById(long requestId, Instant now) {
            FakePendingRequest pending = store.pendingRequests.get(requestId);
            if (pending != null && pending.consumedAt == null) {
                pending.consumedAt = now;
            }
        }

        @Override
        public void deleteHistoryOlderThan(Instant threshold) {
            List<Long> expired = new ArrayList<>();
            for (FakePendingRequest pending : store.pendingRequests.values()) {
                if (pending.requestedAt.isBefore(threshold)) {
                    expired.add(pending.id);
                }
            }
            expired.forEach(store.pendingRequests::remove);
        }
    }

    private static final class FakeTransactionManager implements TransactionManager {
        private final FakeStore store;

        FakeTransactionManager(FakeStore store) {
            this.store = store;
        }

        /**
         * synchronized simulates database row locking: two same-user transactions
         * run serially, so concurrent tests stay deterministic.
         */
        @Override
        public synchronized <T> T inTransaction(TransactionWork<T> work) {
            FakeStore snapshot = store.snapshot();
            store.transactionActive = true;
            try {
                return work.run(null);
            } catch (RuntimeException e) {
                store.restore(snapshot);
                throw e;
            } catch (SQLException e) {
                store.restore(snapshot);
                throw new DataAccessException("transaction giả lập lỗi", e);
            } finally {
                store.transactionActive = false;
            }
        }
    }

    private static final class RecordingEmailSender implements EmailSender {
        String lastEmail;
        String lastTemporaryPassword;
        boolean fail;
        final List<String> sentPasswords = new CopyOnWriteArrayList<>();
        final AtomicInteger sendCalls = new AtomicInteger();
        volatile CountDownLatch sendEntered;
        volatile CountDownLatch sendRelease;

        @Override
        public void sendTemporaryPassword(String email, String temporaryPassword) throws Exception {
            int call = sendCalls.incrementAndGet();
            lastEmail = email;
            lastTemporaryPassword = temporaryPassword;
            sentPasswords.add(temporaryPassword);
            if (call == 1 && sendEntered != null) {
                sendEntered.countDown();
                try {
                    sendRelease.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
            if (fail) {
                throw new Exception("smtp lỗi");
            }
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current;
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
