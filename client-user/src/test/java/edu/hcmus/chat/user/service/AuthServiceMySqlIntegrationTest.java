package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DatabaseConnection;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.PasswordResetTokenDao;
import edu.hcmus.chat.user.dao.PasswordResetTokenDaoImplement;
import edu.hcmus.chat.user.dao.SessionDao;
import edu.hcmus.chat.user.dao.SessionDaoImplement;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.security.TokenUtil;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionValidationResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test AuthService với MySQL/MariaDB thật.
 *
 * <p>Chạy khi {@code CHAT_IT_DB=true} và bảng {@code password_reset_tokens}
 * đã được tạo (xem {@code script/schema.sql}). Test dùng user riêng và dọn
 * sạch sau mỗi lần chạy.</p>
 */
class AuthServiceMySqlIntegrationTest {

    private static final String OLD_PASSWORD = "password123";
    private static final String NEW_PASSWORD = "newPassword456";

    private final UserDao userDao = new UserDaoImplement();
    private final SessionDao sessionDao = new SessionDaoImplement();
    private final PasswordResetTokenDao tokenDao = new PasswordResetTokenDaoImplement();
    private final TransactionManager transactionManager = new JdbcTransactionManager();

    private String username;
    private String email;
    private int userId;
    private MutableClock clock;
    private RecordingEmailSender emailSender;
    private AuthServiceImplement service;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("CHAT_IT_DB")),
                "Bỏ qua integration test: đặt CHAT_IT_DB=true để chạy");

        SessionContext.signOut();
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        username = "it_auth_" + suffix;
        email = "it_auth_" + suffix + "@example.com";

        String hash = BCrypt.hashpw(OLD_PASSWORD, BCrypt.gensalt(4));
        userDao.insertUser(new User(0, username, "IT Auth", email, "",
                LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER), hash);
        userId = userDao.findByUsername(username).orElseThrow().userId();

        clock = new MutableClock(Instant.now());
        emailSender = new RecordingEmailSender();
        service = new AuthServiceImplement(userDao, sessionDao, tokenDao,
                transactionManager, emailSender, clock);
    }

    @AfterEach
    void tearDown() {
        SessionContext.signOut();
        if (userId == 0) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            execute(connection, "DELETE FROM password_reset_tokens WHERE user_id = ?", userId);
            execute(connection, "DELETE FROM user_sessions WHERE user_id = ?", userId);
            execute(connection, "DELETE FROM users WHERE user_id = ?", userId);
        } catch (SQLException e) {
            throw new AssertionError("Không dọn được dữ liệu integration test", e);
        }
    }

    @Test
    void registerRejectsInvalidInputAtServiceBeforeDatabase() {
        assertFalse(service.register("ab", OLD_PASSWORD, "Bob", "bob@example.com",
                "", null, edu.hcmus.chat.common.model.GenderType.MALE),
                "username dưới 3 ký tự");
        assertFalse(service.register("validuser", "abc1234", "Bob", "bob@example.com",
                "", null, edu.hcmus.chat.common.model.GenderType.MALE),
                "mật khẩu 7 ký tự");
        assertFalse(service.register("validuser", OLD_PASSWORD, "Bob", "bob-at-example.com",
                "", null, edu.hcmus.chat.common.model.GenderType.MALE),
                "email thiếu @");
        assertTrue(userDao.findByUsername("validuser").isEmpty(),
                "không được lưu tài khoản khi dữ liệu đầu vào không hợp lệ");
    }

    @Test
    void resetPasswordIsAtomicAndClosesAllSessions() {
        long sessionId = sessionDao.createSession(userId, clock.instant());

        assertTrue(service.requestPasswordReset(email));
        assertTrue(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD));

        assertTrue(BCrypt.checkpw(NEW_PASSWORD, userDao.findByUsername(username).orElseThrow().passwordHash()));
        assertNotNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                "reset phải đóng mọi phiên trên MySQL");
        assertNotNull(tokenDao.findByTokenHash(TokenUtil.sha256Hex(emailSender.lastToken))
                .orElseThrow().consumedAt(), "token phải bị tiêu thụ");
        assertTrue(service.login(username, NEW_PASSWORD));
    }

    @Test
    void jdbcTransactionRollsBackTokenConsumeAndSessionCloseOnMySql() {
        long sessionId = sessionDao.createSession(userId, clock.instant());
        String tokenHash = TokenUtil.sha256Hex("rollback-token-" + UUID.randomUUID());

        transactionManager.inTransaction(connection -> {
            tokenDao.insertToken(connection, userId, tokenHash, clock.instant(),
                    clock.instant().plusSeconds(900));
            return null;
        });

        assertThrows(DataAccessException.class, () -> transactionManager.inTransaction(connection -> {
            long tokenId = tokenDao.findForUpdate(connection, tokenHash).orElseThrow().tokenId();
            if (!tokenDao.consume(connection, tokenId, clock.instant())) {
                throw new DataAccessException("không consume được token");
            }
            sessionDao.closeAllSessions(connection, userId, clock.instant());
            throw new DataAccessException("ép rollback sau khi đã consume và đóng phiên");
        }));

        assertNull(tokenDao.findByTokenHash(tokenHash).orElseThrow().consumedAt(),
                "rollback phải trả token về chưa tiêu thụ");
        assertNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                "rollback phải mở lại phiên đã bị đóng");
    }

    @Test
    void resetRollsBackWhenPasswordUpdateFailsOnMySql() {
        long sessionId = sessionDao.createSession(userId, clock.instant());
        assertTrue(service.requestPasswordReset(email));
        String hashBefore = passwordHashFromDb();

        // Xoá mềm user sau khi đã tạo token: UPDATE password sẽ khớp 0 dòng
        // và service phải rollback thao tác tiêu thụ token.
        softDeleteUser();

        assertFalse(service.confirmPasswordReset(emailSender.lastToken, NEW_PASSWORD));

        assertNull(tokenDao.findByTokenHash(TokenUtil.sha256Hex(emailSender.lastToken))
                .orElseThrow().consumedAt(), "token không được bị tiêu thụ khi update thất bại");
        assertNull(sessionDao.findById(sessionId).orElseThrow().logoutAt());
        assertEquals(hashBefore, passwordHashFromDb());
    }

    @Test
    void twoConcurrentConfirmRequestsWithSameTokenOnlyOneSucceedsOnMySql() throws Exception {
        assertTrue(service.requestPasswordReset(email));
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

            boolean firstResult = first.get(60, TimeUnit.SECONDS);
            boolean secondResult = second.get(60, TimeUnit.SECONDS);

            assertTrue(firstResult ^ secondResult,
                    "SELECT ... FOR UPDATE phải bảo đảm chỉ một request tiêu thụ token");
            assertEquals(1, tokenConsumedCount(token));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rateLimitFivePerHourUsesRealDatabaseHistory() {
        for (int i = 0; i < 5; i++) {
            assertTrue(service.requestPasswordReset(email),
                    "yêu cầu thứ " + (i + 1) + " phải được chấp nhận");
            clock.advance(Duration.ofSeconds(61));
        }

        assertFalse(service.requestPasswordReset(email),
                "yêu cầu thứ 6 trong một giờ phải bị chặn trên MySQL");

        int requestCount = transactionManager.inTransaction(connection ->
                tokenDao.countRequestsSince(connection, userId,
                        clock.instant().minus(Duration.ofHours(1))));
        assertEquals(5, requestCount);
    }

    @Test
    void changePasswordKeepsCurrentSessionAndClosesOthersOnMySql() {
        long currentSession = sessionDao.createSession(userId, clock.instant());
        long otherSession = sessionDao.createSession(userId, clock.instant());

        assertTrue(service.changePassword(username, OLD_PASSWORD, NEW_PASSWORD, currentSession));

        assertTrue(BCrypt.checkpw(NEW_PASSWORD, userDao.findByUsername(username).orElseThrow().passwordHash()));
        assertNull(sessionDao.findById(currentSession).orElseThrow().logoutAt());
        assertNotNull(sessionDao.findById(otherSession).orElseThrow().logoutAt());
    }

    @Test
    void expiredSessionIsClosedInDatabase() {
        long sessionId = sessionDao.createSession(userId, clock.instant().minus(Duration.ofMinutes(31)));
        SessionContext.signIn(userId, username, sessionId);

        assertEquals(SessionValidationResult.EXPIRED, service.validateSession());

        assertNotNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                "phiên hết hạn phải được đóng trong CSDL");
        assertFalse(SessionContext.isSignedIn());
    }

    @Test
    void recentActivityCannotExtendAbsoluteTwelveHourLifetime() {
        Instant loginAt = clock.instant().minus(Duration.ofHours(12).plusMinutes(1));
        long sessionId = sessionDao.createSession(userId, loginAt);
        sessionDao.touch(sessionId, clock.instant());
        SessionContext.signIn(userId, username, sessionId);

        assertEquals(SessionValidationResult.EXPIRED, service.touchSession());

        assertNotNull(sessionDao.findById(sessionId).orElseThrow().logoutAt());
    }

    @Test
    void sessionExpiryDoesNotDependOnJvmDefaultTimeZone() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Saigon"));
            long sessionId = sessionDao.createSession(userId,
                    clock.instant().minus(Duration.ofMinutes(31)));
            SessionContext.signIn(userId, username, sessionId);

            assertEquals(SessionValidationResult.EXPIRED, service.validateSession(),
                    "idle timeout phải đúng dù JVM không chạy ở UTC");

            assertNotNull(sessionDao.findById(sessionId).orElseThrow().logoutAt());
        } finally {
            TimeZone.setDefault(original);
        }
    }

    @Test
    void changePasswordKeepsCurrentSessionAndLocksItInTransaction() {
        long currentSession = sessionDao.createSession(userId, clock.instant());
        long otherSession = sessionDao.createSession(userId, clock.instant());
        SessionContext.signIn(userId, username, currentSession);

        assertTrue(service.changePassword(username, OLD_PASSWORD, NEW_PASSWORD));

        assertTrue(BCrypt.checkpw(NEW_PASSWORD,
                userDao.findByUsername(username).orElseThrow().passwordHash()));
        assertNull(sessionDao.findById(currentSession).orElseThrow().logoutAt(),
                "phiên hiện tại phải được giữ");
        assertNotNull(sessionDao.findById(otherSession).orElseThrow().logoutAt(),
                "các phiên khác phải bị thu hồi");
    }

    @Test
    void changePasswordRejectsExpiredSessionFromInsideTransaction() {
        long sessionId = sessionDao.createSession(userId,
                clock.instant().minus(Duration.ofMinutes(31)));
        SessionContext.signIn(userId, username, sessionId);
        String hashBefore = userDao.findByUsername(username).orElseThrow().passwordHash();

        assertFalse(service.changePassword(username, OLD_PASSWORD, NEW_PASSWORD));

        assertEquals(hashBefore, userDao.findByUsername(username).orElseThrow().passwordHash(),
                "phiên hết hạn không được đổi mật khẩu");
    }

    // ------------------------------------------------------------- helpers

    private String passwordHashFromDb() {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT password_hash FROM users WHERE user_id = ?")) {
            statement.setInt(1, userId);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                return rs.getString(1);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private void softDeleteUser() {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = ?")) {
            statement.setInt(1, userId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private int tokenConsumedCount(String rawToken) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM password_reset_tokens WHERE token_hash = ? AND consumed_at IS NOT NULL")) {
            statement.setString(1, TokenUtil.sha256Hex(rawToken));
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static void execute(Connection connection, String sql, int parameter) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, parameter);
            statement.executeUpdate();
        }
    }

    private static final class RecordingEmailSender implements EmailSender {
        volatile String lastToken;

        @Override
        public void sendResetToken(String email, String token) {
            lastToken = token;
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
