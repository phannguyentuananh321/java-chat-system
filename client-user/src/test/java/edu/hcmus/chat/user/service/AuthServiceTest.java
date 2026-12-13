package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.common.model.UserSession;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DuplicateKeyException;
import edu.hcmus.chat.user.dao.PasswordResetTokenDao;
import edu.hcmus.chat.user.dao.SessionDao;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.TransactionWork;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.security.TokenUtil;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit test AuthService với DAO giả lập trong bộ nhớ.
 *
 * FakeTransactionManager snapshot dữ liệu trước mỗi transaction và khôi phục
 * khi có exception, nên các test rollback kiểm tra đúng ngữ nghĩa commit/rollback
 * mà không cần CSDL thật.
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
        service = new AuthServiceImplement(fakes.userDao, fakes.sessionDao, fakes.tokenDao,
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
    void requestResetStoresTokenAndDoesNotChangePassword() {
        String hashBefore = store.usersById.get(1).passwordHash();

        assertTrue(service.requestPasswordReset("alice@example.com"));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash());
        assertEquals(1, store.tokens.size());
        assertNotNull(emailSender.lastToken);
        assertEquals("alice@example.com", emailSender.lastEmail);
        assertTrue(store.tokens.values().stream().allMatch(token -> token.consumedAt == null));
    }

    @Test
    void requestResetEmailFailureInvalidatesTokenAndKeepsPassword() {
        String hashBefore = store.usersById.get(1).passwordHash();
        emailSender.fail = true;

        assertFalse(service.requestPasswordReset("alice@example.com"));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash(),
                "email lỗi không được làm đổi mật khẩu");
        assertEquals(1, store.tokens.size(), "token vẫn còn dòng lịch sử");
        assertTrue(store.tokens.values().stream().allMatch(token -> token.consumedAt != null),
                "token phải bị vô hiệu hoá khi không gửi được email");
    }

    @Test
    void requestResetRejectsSecondRequestWithinOneMinute() {
        assertTrue(service.requestPasswordReset("alice@example.com"));
        assertFalse(service.requestPasswordReset("alice@example.com"));

        assertEquals(1, store.tokens.size());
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
        assertEquals(5, store.tokens.size());
    }

    @Test
    void requestResetIsAllowedAgainAfterWindowSlides() {
        for (int i = 0; i < 5; i++) {
            assertTrue(service.requestPasswordReset("alice@example.com"));
            clock.advance(Duration.ofSeconds(61));
        }
        assertFalse(service.requestPasswordReset("alice@example.com"));

        // Trượt qua mốc 1 giờ của yêu cầu đầu tiên
        clock.advance(Duration.ofMinutes(60));
        assertTrue(service.requestPasswordReset("alice@example.com"));
    }

    // ------------------------------------------------------- confirm reset

    @Test
    void confirmResetUpdatesPasswordClosesAllSessionsAndConsumesToken() {
        long openSession = createSession(1, START);
        assertTrue(service.requestPasswordReset("alice@example.com"));

        assertTrue(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD));

        User updated = store.usersById.get(1);
        assertTrue(BCrypt.checkpw(NEW_PASSWORD, updated.passwordHash()));
        assertFalse(BCrypt.checkpw(OLD_PASSWORD, updated.passwordHash()));
        assertNotNull(store.sessions.get(openSession).logoutAt, "reset phải đóng mọi phiên");
        assertNotNull(store.tokens.values().iterator().next().consumedAt);
        assertTrue(service.login("alice", NEW_PASSWORD));
    }

    @Test
    void confirmResetRollsBackWhenPasswordUpdateFails() {
        long openSession = createSession(1, START);
        assertTrue(service.requestPasswordReset("alice@example.com"));
        String hashBefore = store.usersById.get(1).passwordHash();
        store.failNextPasswordUpdate = true;

        assertFalse(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD));

        assertEquals(hashBefore, store.usersById.get(1).passwordHash());
        assertNull(store.sessions.get(openSession).logoutAt,
                "session không được đóng khi mật khẩu chưa đổi");
        assertNull(store.tokens.values().iterator().next().consumedAt,
                "token phải được rollback, không bị tiêu thụ");
    }

    @Test
    void confirmResetRejectsExpiredTokenWithoutChangingPassword() {
        assertTrue(service.requestPasswordReset("alice@example.com"));
        String hashBefore = store.usersById.get(1).passwordHash();

        clock.advance(Duration.ofMinutes(16));

        assertFalse(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD));
        assertEquals(hashBefore, store.usersById.get(1).passwordHash());
        assertNull(store.tokens.values().iterator().next().consumedAt);
    }

    @Test
    void confirmResetRejectsShortNewPasswordWithoutConsumingToken() {
        assertTrue(service.requestPasswordReset("alice@example.com"));
        String hashBefore = store.usersById.get(1).passwordHash();

        assertFalse(service.confirmPasswordReset(emailSender.lastToken, "abc1234"));
        assertFalse(service.confirmPasswordReset(emailSender.lastToken, "a".repeat(73)),
                "mật khẩu mới vượt 72 byte UTF-8 cũng không được tiêu thụ token");

        assertEquals(hashBefore, store.usersById.get(1).passwordHash());
        assertNull(store.tokens.values().iterator().next().consumedAt,
                "token không được tiêu thụ khi mật khẩu mới bị chính sách loại");
        assertTrue(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD),
                "token vẫn dùng lại được với mật khẩu đạt chính sách");
    }

    @Test
    void confirmResetRejectsReusedToken() {
        assertTrue(service.requestPasswordReset("alice@example.com"));
        assertTrue(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD));

        assertFalse(service.confirmPasswordReset(emailSender.lastToken, "anotherPassword789"));
    }

    @Test
    void twoConcurrentConfirmRequestsWithSameTokenOnlyOneSucceeds() throws Exception {
        assertTrue(service.requestPasswordReset("alice@example.com"));
        String token = emailSender.lastToken;

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Boolean> first = executor.submit(() -> {
                start.await();
                return service.confirmPasswordReset(token, NEW_PASSWORD);
            });
            Future<Boolean> second = executor.submit(() -> {
                start.await();
                return service.confirmPasswordReset(token, "anotherPassword789");
            });
            start.countDown();

            boolean firstResult = first.get(10, TimeUnit.SECONDS);
            boolean secondResult = second.get(10, TimeUnit.SECONDS);
            assertTrue(firstResult ^ secondResult, "chỉ một yêu cầu được tiêu thụ token");
            assertEquals(1, store.tokens.values().stream().filter(t -> t.consumedAt != null).count());
        } finally {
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

    // ------------------------------------------- heartbeat / phiên bị thay thế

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
        final FakePasswordResetTokenDao tokenDao;
        final FakeTransactionManager transactionManager;

        Fakes(FakeStore store) {
            this.userDao = new FakeUserDao(store);
            this.sessionDao = new FakeSessionDao(store);
            this.tokenDao = new FakePasswordResetTokenDao(store);
            this.transactionManager = new FakeTransactionManager(store);
        }
    }

    private static final class FakeStore {
        int nextUserId = 1;
        long nextSessionId = 1;
        long nextTokenId = 1;
        final Map<Integer, User> usersById = new LinkedHashMap<>();
        final Map<String, Integer> userIdByUsername = new HashMap<>();
        final Map<String, Integer> userIdByEmail = new HashMap<>();
        final Map<Long, FakeSession> sessions = new LinkedHashMap<>();
        final Map<Long, FakeToken> tokens = new LinkedHashMap<>();

        // công tắc lỗi dùng cho test, không nằm trong snapshot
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
            copy.nextTokenId = nextTokenId;
            copy.usersById.putAll(usersById);
            copy.userIdByUsername.putAll(userIdByUsername);
            copy.userIdByEmail.putAll(userIdByEmail);
            for (FakeSession session : sessions.values()) {
                copy.sessions.put(session.id, new FakeSession(session.id, session.userId,
                        session.loginAt, session.lastSeenAt, session.logoutAt));
            }
            for (FakeToken token : tokens.values()) {
                copy.tokens.put(token.id, new FakeToken(token.id, token.userId, token.hash,
                        token.requestedAt, token.expiresAt, token.consumedAt, token.attempts));
            }
            return copy;
        }

        void restore(FakeStore snapshot) {
            nextUserId = snapshot.nextUserId;
            nextSessionId = snapshot.nextSessionId;
            nextTokenId = snapshot.nextTokenId;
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
            tokens.clear();
            for (FakeToken token : snapshot.tokens.values()) {
                tokens.put(token.id, new FakeToken(token.id, token.userId, token.hash,
                        token.requestedAt, token.expiresAt, token.consumedAt, token.attempts));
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

    private static final class FakeToken {
        final long id;
        final int userId;
        final String hash;
        final Instant requestedAt;
        final Instant expiresAt;
        Instant consumedAt;
        int attempts;

        FakeToken(long id, int userId, String hash, Instant requestedAt, Instant expiresAt,
                  Instant consumedAt, int attempts) {
            this.id = id;
            this.userId = userId;
            this.hash = hash;
            this.requestedAt = requestedAt;
            this.expiresAt = expiresAt;
            this.consumedAt = consumedAt;
            this.attempts = attempts;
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
        public int updateProfile(Connection connection, int userId, String fullName, String address,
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

    private static final class FakePasswordResetTokenDao implements PasswordResetTokenDao {
        private final FakeStore store;

        FakePasswordResetTokenDao(FakeStore store) {
            this.store = store;
        }

        @Override
        public void insertToken(Connection connection, int userId, String tokenHash,
                                Instant requestedAt, Instant expiresAt) {
            long id = store.nextTokenId++;
            store.tokens.put(id, new FakeToken(id, userId, tokenHash, requestedAt, expiresAt, null, 0));
        }

        @Override
        public int countRequestsSince(Connection connection, int userId, Instant since) {
            int count = 0;
            for (FakeToken token : store.tokens.values()) {
                if (token.userId == userId && !token.requestedAt.isBefore(since)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public Optional<ResetToken> findForUpdate(Connection connection, String tokenHash) {
            return findByHash(tokenHash);
        }

        @Override
        public Optional<ResetToken> findByTokenHash(String tokenHash) {
            return findByHash(tokenHash);
        }

        private Optional<ResetToken> findByHash(String tokenHash) {
            for (FakeToken token : store.tokens.values()) {
                if (token.hash.equals(tokenHash)) {
                    return Optional.of(new ResetToken(token.id, token.userId, token.hash,
                            token.requestedAt, token.expiresAt, token.consumedAt, token.attempts));
                }
            }
            return Optional.empty();
        }

        @Override
        public synchronized boolean consume(Connection connection, long tokenId, Instant now) {
            FakeToken token = store.tokens.get(tokenId);
            if (token == null || token.consumedAt != null) {
                return false;
            }
            token.consumedAt = now;
            return true;
        }

        @Override
        public void incrementAttempts(Connection connection, long tokenId) {
            FakeToken token = store.tokens.get(tokenId);
            if (token != null) {
                token.attempts++;
            }
        }

        @Override
        public void invalidateRemaining(Connection connection, int userId, long exceptTokenId, Instant now) {
            for (FakeToken token : store.tokens.values()) {
                if (token.userId == userId && token.id != exceptTokenId && token.consumedAt == null) {
                    token.consumedAt = now;
                }
            }
        }

        @Override
        public void invalidateByTokenHash(String tokenHash, Instant now) {
            for (FakeToken token : store.tokens.values()) {
                if (token.hash.equals(tokenHash) && token.consumedAt == null) {
                    token.consumedAt = now;
                }
            }
        }

        @Override
        public void deleteHistoryOlderThan(Instant threshold) {
            List<Long> expired = new ArrayList<>();
            for (FakeToken token : store.tokens.values()) {
                if (token.requestedAt.isBefore(threshold)) {
                    expired.add(token.id);
                }
            }
            expired.forEach(store.tokens::remove);
        }
    }

    private static final class FakeTransactionManager implements TransactionManager {
        private final FakeStore store;

        FakeTransactionManager(FakeStore store) {
            this.store = store;
        }

        /**
         * synchronized mô phỏng khoá dòng của CSDL: hai transaction cùng người dùng
         * được thực thi tuần tự, nên test đồng thời vẫn có kết quả xác định.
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
        String lastToken;
        boolean fail;

        @Override
        public void sendResetToken(String email, String token) throws Exception {
            lastEmail = email;
            lastToken = token;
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
