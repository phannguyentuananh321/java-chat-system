package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DatabaseConnection;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.PasswordResetRequestDao;
import edu.hcmus.chat.user.dao.PasswordResetRequestDaoImplement;
import edu.hcmus.chat.user.dao.SessionDao;
import edu.hcmus.chat.user.dao.SessionDaoImplement;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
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
 * AuthService integration test against a real MySQL/MariaDB.
 *
 * <p>Runs when {@code CHAT_IT_DB=true} and the {@code password_reset_requests} table
 * exists (see {@code script/schema.sql} or migration 003). Uses its own user
 * and cleans up after every run.</p>
 */
class AuthServiceMySqlIntegrationTest {

    private static final String OLD_PASSWORD = "password123";
    private static final String NEW_PASSWORD = "newPassword456";

    private final UserDao userDao = new UserDaoImplement();
    private final SessionDao sessionDao = new SessionDaoImplement();
    private final PasswordResetRequestDao resetRequestDao = new PasswordResetRequestDaoImplement();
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
        service = new AuthServiceImplement(userDao, sessionDao, resetRequestDao,
                transactionManager, emailSender, clock);
    }

    @AfterEach
    void tearDown() {
        SessionContext.signOut();
        if (userId == 0) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            execute(connection, "DELETE FROM password_reset_requests WHERE user_id = ?", userId);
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
    void requestResetActivatesTemporaryPasswordAtomicallyOnMySql() {
        long sessionId = sessionDao.createSession(userId, clock.instant());

        assertTrue(service.requestPasswordReset(email));

        String temporaryPassword = emailSender.lastTemporaryPassword;
        assertNotNull(temporaryPassword);
        assertTrue(BCrypt.checkpw(temporaryPassword,
                userDao.findByUsername(username).orElseThrow().passwordHash()),
                "mật khẩu tạm trong email phải đăng nhập được sau kích hoạt");
        assertFalse(BCrypt.checkpw(OLD_PASSWORD, passwordHashFromDb()),
                "mật khẩu cũ không còn dùng được sau kích hoạt");
        assertNotNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                "kích hoạt phải đóng mọi phiên trên MySQL");
        assertEquals(1, pendingConsumedCountForUser(), "yêu cầu chờ phải bị tiêu thụ khi kích hoạt");
        assertTrue(service.login(username, temporaryPassword));
        assertFalse(service.login(username, OLD_PASSWORD));
    }

    @Test
    void temporaryPasswordDeliveredThroughGreenMailLogsInOnRealDatabase() throws Exception {
        int port = freePort();
        var greenMail = new com.icegreen.greenmail.util.GreenMail(
                new com.icegreen.greenmail.util.ServerSetup(port, "127.0.0.1", "smtp"));
        greenMail.start();
        try {
            SmtpEmailSender smtpSender = new SmtpEmailSender(new SmtpConfig(
                    "127.0.0.1", port, null, null, "noreply@chat.hcmus.edu.vn",
                    SmtpConfig.Security.NONE));
            AuthServiceImplement smtpService = new AuthServiceImplement(userDao, sessionDao, resetRequestDao,
                    transactionManager, smtpSender, clock);
            long sessionId = sessionDao.createSession(userId, clock.instant());

            assertTrue(smtpService.requestPasswordReset(email));

            javax.mail.internet.MimeMessage[] received = greenMail.getReceivedMessages();
            assertEquals(1, received.length, "GreenMail phải nhận đúng một thư");
            assertEquals(email,
                    ((javax.mail.internet.InternetAddress) received[0].getRecipients(
                            javax.mail.Message.RecipientType.TO)[0]).getAddress());
            String temporaryPassword = extractTemporaryPassword(extractText(received[0]));

            assertTrue(BCrypt.checkpw(temporaryPassword, passwordHashFromDb()),
                    "mật khẩu trong thư GreenMail phải là mật khẩu đã lưu hash trong DB");
            assertTrue(smtpService.login(username, temporaryPassword),
                    "đăng nhập thật bằng mật khẩu nhận qua GreenMail phải thành công");
            SessionContext.signOut();
            assertFalse(smtpService.login(username, OLD_PASSWORD));
            assertNotNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                    "kích hoạt qua đường SMTP thật phải đóng phiên cũ");
        } finally {
            greenMail.stop();
        }
    }

    @Test
    void jdbcTransactionRollsBackPendingConsumeAndSessionCloseOnMySql() {
        long sessionId = sessionDao.createSession(userId, clock.instant());
        String pendingHash = BCrypt.hashpw("pending-" + UUID.randomUUID(), BCrypt.gensalt(4));

        long requestId = transactionManager.inTransaction(connection ->
                resetRequestDao.insertPending(connection, userId, pendingHash, clock.instant(),
                        clock.instant().plusSeconds(900)));

        assertThrows(DataAccessException.class, () -> transactionManager.inTransaction(connection -> {
            long pendingId = resetRequestDao.findPendingForUpdate(connection, requestId)
                    .orElseThrow().requestId();
            if (!resetRequestDao.consume(connection, pendingId, clock.instant())) {
                throw new DataAccessException("không consume được yêu cầu chờ");
            }
            sessionDao.closeAllSessions(connection, userId, clock.instant());
            throw new DataAccessException("ép rollback sau khi đã consume và đóng phiên");
        }));

        assertNull(pendingConsumedAt(requestId),
                "rollback phải trả yêu cầu chờ về chưa tiêu thụ");
        assertNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                "rollback phải mở lại phiên đã bị đóng");
    }

    @Test
    void activationFailureAfterSendKeepsOldPasswordOnMySql() throws Exception {
        long sessionId = sessionDao.createSession(userId, clock.instant());
        String hashBefore = passwordHashFromDb();
        emailSender.sendEntered = new CountDownLatch(1);
        emailSender.sendRelease = new CountDownLatch(1);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> request = executor.submit(() -> service.requestPasswordReset(email));
            assertTrue(emailSender.sendEntered.await(10, TimeUnit.SECONDS),
                    "yêu cầu chờ phải được tạo trước khi gửi email");
            long pendingId = latestPendingIdFromDb();

            // Soft-delete the user while sending: the activation UPDATE will
            // match 0 rows and must roll back, keeping the old password.
            softDeleteUser();
            emailSender.sendRelease.countDown();

            assertFalse(request.get(60, TimeUnit.SECONDS),
                    "kích hoạt thất bại sau khi gửi phải báo thất bại, không báo thành công giả");
            assertTrue(pendingConsumedAt(pendingId) != null,
                    "mật khẩu tạm đã gửi nhưng kích hoạt lỗi phải bị vô hiệu hoá");
            assertNull(sessionDao.findById(sessionId).orElseThrow().logoutAt(),
                    "phiên không được bị đóng khi kích hoạt thất bại");
            assertEquals(hashBefore, passwordHashFromDb());
        } finally {
            emailSender.sendRelease.countDown();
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
                resetRequestDao.countRequestsSince(connection, userId,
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

    private long latestPendingIdFromDb() {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT request_id FROM password_reset_requests WHERE user_id = ? "
                             + "ORDER BY request_id DESC LIMIT 1")) {
            statement.setInt(1, userId);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private Instant pendingConsumedAt(long requestId) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT consumed_at FROM password_reset_requests WHERE request_id = ?")) {
            statement.setLong(1, requestId);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                java.sql.Timestamp consumedAt = rs.getTimestamp(1);
                return consumedAt == null ? null : consumedAt.toInstant();
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private int pendingConsumedCountForUser() {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM password_reset_requests "
                             + "WHERE user_id = ? AND consumed_at IS NOT NULL")) {
            statement.setInt(1, userId);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static int freePort() throws Exception {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String extractText(javax.mail.internet.MimeMessage message) throws Exception {
        // Read raw bytes and re-parse with Jakarta Mail (the sender uses Jakarta,
        // GreenMail returns javax.mail MimeMessages) to avoid handler conflicts.
        var rawOut = new java.io.ByteArrayOutputStream();
        message.writeTo(rawOut);
        byte[] raw = rawOut.toByteArray();
        var jakartaMessage = new jakarta.mail.internet.MimeMessage(
                jakarta.mail.Session.getInstance(new java.util.Properties()),
                new java.io.ByteArrayInputStream(raw));
        Object content = jakartaMessage.getContent();
        if (content instanceof String text) {
            return text;
        }
        if (content instanceof jakarta.mail.Multipart multipart) {
            StringBuilder body = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                Object partContent = multipart.getBodyPart(i).getContent();
                if (partContent instanceof String text) {
                    body.append(text);
                }
            }
            return body.toString();
        }
        return String.valueOf(content);
    }

    private static String extractTemporaryPassword(String body) {
        String marker = "là: ";
        int start = body.indexOf(marker);
        assertTrue(start >= 0, "thư phải chứa mật khẩu tạm thời đánh dấu rõ ràng");
        int valueStart = start + marker.length();
        int valueEnd = body.indexOf('\n', valueStart);
        return body.substring(valueStart, valueEnd < 0 ? body.length() : valueEnd).trim();
    }

    private static void execute(Connection connection, String sql, int parameter) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, parameter);
            statement.executeUpdate();
        }
    }

    private static final class RecordingEmailSender implements EmailSender {
        volatile String lastTemporaryPassword;
        volatile CountDownLatch sendEntered;
        volatile CountDownLatch sendRelease;

        @Override
        public void sendTemporaryPassword(String email, String temporaryPassword) throws Exception {
            lastTemporaryPassword = temporaryPassword;
            CountDownLatch entered = sendEntered;
            if (entered != null) {
                entered.countDown();
                try {
                    sendRelease.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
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
