package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.model.UserProfile;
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
 * UserDao / reset-request DAO integration test against a real MySQL/MariaDB.
 *
 * <p>Runs only when {@code CHAT_IT_DB=true} and the schema from
 * {@code script/schema.sql} has been loaded into {@code chat_system}.</p>
 */
class UserDaoIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();
    private final PasswordResetRequestDao resetRequestDao = new PasswordResetRequestDaoImplement();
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
                    "DELETE FROM password_reset_requests WHERE user_id = ?")) {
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
    void profileStartsAtVersionZeroAndUpdateIncrementsVersion() {
        transactionManager.inTransaction(connection -> {
            UserProfile profile = userDao.findProfileByIdForUpdate(connection, userId).orElseThrow();
            assertEquals(0, profile.version());
            assertEquals(username, profile.username());
            assertEquals(email, profile.email());

            int rows = userDao.updateProfile(connection, userId, "Updated Name", email,
                    "Ha Noi", LocalDate.of(1999, 2, 3), GenderType.FEMALE, 0);
            assertEquals(1, rows);
            return null;
        });

        UserProfile saved = userDao.findProfileById(userId).orElseThrow();
        assertEquals("Updated Name", saved.fullName());
        assertEquals("Ha Noi", saved.address());
        assertEquals(LocalDate.of(1999, 2, 3), saved.dateOfBirth());
        assertEquals(GenderType.FEMALE, saved.gender());
        assertEquals(1, saved.version());
        assertEquals(email, saved.email());
    }

    @Test
    void staleProfileUpdateReturnsZeroAndDoesNotOverwrite() {
        transactionManager.inTransaction(connection -> {
            assertEquals(1, userDao.updateProfile(connection, userId, "First Writer", email,
                    "Ha Noi", null, GenderType.FEMALE, 0));
            assertEquals(0, userDao.updateProfile(connection, userId, "Second Writer", email,
                    "Da Nang", null, GenderType.MALE, 0));
            return null;
        });

        UserProfile saved = userDao.findProfileById(userId).orElseThrow();
        assertEquals("First Writer", saved.fullName());
        assertEquals("Ha Noi", saved.address());
        assertEquals(1, saved.version());
    }

    @Test
    void updateReturnsOneEvenWhenOnlyVersionChanges() {
        // Proven at the SQL layer: even with identical profile fields, version still
        // increments so executeUpdate returns 1. Hence rows == 0 never means
        // "data unchanged".
        transactionManager.inTransaction(connection -> {
            assertEquals(1, userDao.updateProfile(connection, userId, "Integration Test", email,
                    "", LocalDate.of(2000, 1, 1), GenderType.OTHER, 0));
            assertEquals(1, userDao.updateProfile(connection, userId, "Integration Test", email,
                    "", LocalDate.of(2000, 1, 1), GenderType.OTHER, 1));
            return null;
        });

        assertEquals(2, userDao.findProfileById(userId).orElseThrow().version());
    }

    @Test
    void profileOfSoftDeletedUserIsNotFoundAndCannotBeUpdated() throws SQLException {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = ?")) {
            statement.setInt(1, userId);
            statement.executeUpdate();
        }

        assertTrue(userDao.findProfileById(userId).isEmpty());
        try (Connection connection = DatabaseConnection.getConnection()) {
            assertEquals(0, userDao.updateProfile(connection, userId, "Ghost", email,
                    "", null, GenderType.OTHER, 0));
        }
    }

    @Test
    void pendingResetRequestCanOnlyBeConsumedOnce() {
        Instant now = Instant.now();
        String pendingHash = UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");

        long requestId = transactionManager.inTransaction(connection ->
                resetRequestDao.insertPending(connection, userId, pendingHash, now, now.plusSeconds(900)));

        int requestCount = transactionManager.inTransaction(connection ->
                resetRequestDao.countRequestsSince(connection, userId, now.minusSeconds(60)));
        assertEquals(1, requestCount);

        boolean firstConsume = transactionManager.inTransaction(connection ->
                resetRequestDao.consume(connection,
                        resetRequestDao.findPendingForUpdate(connection, requestId).orElseThrow().requestId(), now));
        boolean secondConsume = transactionManager.inTransaction(connection ->
                resetRequestDao.consume(connection,
                        resetRequestDao.findPendingForUpdate(connection, requestId).orElseThrow().requestId(), now));
        assertTrue(firstConsume);
        assertFalse(secondConsume);
    }
}
