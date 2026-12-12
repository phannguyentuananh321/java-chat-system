package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test UserDao / token DAO với MySQL thật.
 *
 * <p>Chỉ chạy khi biến môi trường {@code CHAT_IT_DB=true} và schema
 * {@code script/schema.sql} đã được nạp vào {@code chat_system}.</p>
 */
class UserDaoIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();
    private final PasswordResetTokenDao tokenDao = new PasswordResetTokenDaoImplement();
    private final TransactionManager transactionManager = new JdbcTransactionManager();

    private String username;
    private String email;
    private int userId;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("CHAT_IT_DB")),
                "Bỏ qua integration test: đặt CHAT_IT_DB=true để chạy");

        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        username = "it_" + suffix;
        email = "it_" + suffix + "@example.com";

        User user = new User(0, username, "Integration Test", email, "",
                LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER);
        userDao.insertUser(user, "$2a$04$integrationtesthash000000000000000000000000000000");
        userId = userDao.findByUsername(username).orElseThrow().userId();
    }

    @AfterEach
    void tearDown() {
        if (username == null) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM password_reset_tokens WHERE user_id = ?")) {
                statement.setInt(1, userId);
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM user_sessions WHERE user_id = ?")) {
                statement.setInt(1, userId);
                statement.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM users WHERE user_id = ?")) {
                statement.setInt(1, userId);
                statement.executeUpdate();
            }
        } catch (SQLException e) {
            throw new AssertionError("Không dọn được dữ liệu integration test", e);
        }
    }

    @Test
    void insertThenFindByUsernameAndEmail() {
        Optional<User> byUsername = userDao.findByUsername(username);
        Optional<User> byEmail = userDao.findByEmail(email);

        assertTrue(byUsername.isPresent());
        assertTrue(byEmail.isPresent());
        assertEquals(userId, byUsername.get().userId());
        assertEquals(username, byEmail.get().username());
    }

    @Test
    void duplicateEmailThrowsDuplicateKeyException() {
        String otherUsername = username + "b";
        User other = new User(0, otherUsername, "Other", email, "",
                null, GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER);

        assertThrows(DuplicateKeyException.class,
                () -> userDao.insertUser(other, "$2a$04$otherhash000000000000000000000000000000000000"));
    }

    @Test
    void updatePasswordByUserIdPersists() {
        int updated = userDao.updatePasswordByUserId(userId, "$2a$04$newhash0000000000000000000000000000000000000", false);

        assertEquals(1, updated);
        assertEquals("$2a$04$newhash0000000000000000000000000000000000000",
                userDao.findByUsername(username).orElseThrow().passwordHash());
    }

    @Test
    void resetTokenCanOnlyBeConsumedOnce() {
        Instant now = Instant.now();
        String hash = UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");

        transactionManager.inTransaction(connection -> {
            tokenDao.insertToken(connection, userId, hash, now, now.plusSeconds(900));
            return null;
        });

        int requestCount = transactionManager.inTransaction(connection ->
                tokenDao.countRequestsSince(connection, userId, now.minusSeconds(60)));
        assertEquals(1, requestCount);

        boolean firstConsume = transactionManager.inTransaction(connection ->
                tokenDao.consume(connection, tokenDao.findForUpdate(connection, hash).orElseThrow().tokenId(), now));
        boolean secondConsume = transactionManager.inTransaction(connection ->
                tokenDao.consume(connection, tokenDao.findForUpdate(connection, hash).orElseThrow().tokenId(), now));
        assertTrue(firstConsume);
        assertFalse(secondConsume);
    }
}
