package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.dao.DatabaseConnection;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.session.SessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Optimistic-locking integration test against a real MySQL/MariaDB.
 *
 * <p>Runs only when {@code CHAT_IT_DB=true} and the schema is loaded. Simulates two
 * devices reading one profile and saving in turn.</p>
 */
class UserProfileServiceMySqlIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();
    private final UserProfileService service = new UserProfileServiceImplement(
            userDao, new JdbcTransactionManager(), Clock.systemUTC());

    private String username;
    private int userId;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("CHAT_IT_DB")),
                "Bỏ qua integration test: đặt CHAT_IT_DB=true để chạy");

        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        username = "pf_" + suffix;
        User user = new User(0, username, "Integration Test", "pf_" + suffix + "@example.com", "",
                LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER);
        userDao.insertUser(user, "$2a$04$integrationtesthash000000000000000000000000000000");
        userId = userDao.findByUsername(username).orElseThrow().userId();

        SessionContext.signOut();
        SessionContext.signIn(userId, username, 1L);
    }

    @AfterEach
    void tearDown() {
        SessionContext.signOut();
        if (username == null) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            delete(connection, "DELETE FROM password_reset_requests WHERE user_id = ?");
            delete(connection, "DELETE FROM user_sessions WHERE user_id = ?");
            delete(connection, "DELETE FROM users WHERE user_id = ?");
        } catch (SQLException e) {
            throw new AssertionError("Không dọn được dữ liệu integration test", e);
        }
    }

    private void delete(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            statement.executeUpdate();
        }
    }

    @Test
    void twoDevicesEditingSameProfileOnlyFirstWriterWins() {
        UserProfile deviceA = service.getCurrentProfile().orElseThrow();
        UserProfile deviceB = service.getCurrentProfile().orElseThrow();
        assertEquals(0, deviceA.version());
        assertEquals(0, deviceB.version());

        assertEquals(ProfileUpdateResult.SUCCESS, service.updateCurrentProfile(
                deviceA.version(), "Device A", deviceA.email(), "Ha Noi", null, GenderType.FEMALE));
        assertEquals(ProfileUpdateResult.STALE_DATA, service.updateCurrentProfile(
                deviceB.version(), "Device B", deviceB.email(), "Da Nang", null, GenderType.MALE));

        UserProfile saved = service.getCurrentProfile().orElseThrow();
        assertEquals("Device A", saved.fullName());
        assertEquals("Ha Noi", saved.address());
        assertEquals(GenderType.FEMALE, saved.gender());
        assertEquals(1, saved.version());
    }

    @Test
    void staleUpdateReleasesRowLockSoAnotherWriterCanProceed() throws SQLException {
        UserProfile current = service.getCurrentProfile().orElseThrow();
        assertEquals(ProfileUpdateResult.SUCCESS, service.updateCurrentProfile(
                current.version(), "First Writer", current.email(), "", null, GenderType.OTHER));
        assertEquals(ProfileUpdateResult.STALE_DATA, service.updateCurrentProfile(
                current.version(), "Second Writer", current.email(), "", null, GenderType.OTHER));

        // If the STALE_DATA transaction still held its lock, the UPDATE below
        // would block until timeout instead of returning 1 immediately.
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE users SET full_name = ?, version = version + 1 "
                             + "WHERE user_id = ? AND version = ?")) {
            statement.setQueryTimeout(3);
            statement.setString(1, "After Lock Release");
            statement.setInt(2, userId);
            statement.setInt(3, current.version() + 1);
            assertEquals(1, statement.executeUpdate());
        }

        assertEquals("After Lock Release", service.getCurrentProfile().orElseThrow().fullName());
    }

    @Test
    void noOpSaveKeepsVersion() {
        UserProfile current = service.getCurrentProfile().orElseThrow();

        assertEquals(ProfileUpdateResult.SUCCESS, service.updateCurrentProfile(
                current.version(), current.fullName(), current.email(), current.address(),
                current.dateOfBirth(), current.gender()));

        UserProfile after = service.getCurrentProfile().orElseThrow();
        assertEquals(0, after.version());
        assertEquals(current.fullName(), after.fullName());
    }

    @Test
    void updateRejectsFutureDateOfBirth() {
        UserProfile current = service.getCurrentProfile().orElseThrow();

        assertEquals(ProfileUpdateResult.INVALID_INPUT, service.updateCurrentProfile(
                current.version(), "Future Person", current.email(), "", LocalDate.now().plusDays(1), GenderType.OTHER));
        assertEquals(0, service.getCurrentProfile().orElseThrow().version());
    }

    @Test
    void updateEmailSucceedsAndDuplicateEmailIsRejected() throws SQLException {
        UserProfile current = service.getCurrentProfile().orElseThrow();
        String newEmail = "pf_changed_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + "@example.com";

        assertEquals(ProfileUpdateResult.SUCCESS, service.updateCurrentProfile(
                current.version(), current.fullName(), newEmail, current.address(),
                current.dateOfBirth(), current.gender()));
        UserProfile afterEmailChange = service.getCurrentProfile().orElseThrow();
        assertEquals(newEmail, afterEmailChange.email());
        assertEquals(current.version() + 1, afterEmailChange.version());

        String otherUsername = "pf_other_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String otherEmail = otherUsername + "@example.com";
        userDao.insertUser(new User(0, otherUsername, "Other", otherEmail, "",
                        LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER),
                "$2a$04$integrationtesthash000000000000000000000000000000");
        int otherUserId = userDao.findByUsername(otherUsername).orElseThrow().userId();
        try {
            assertEquals(ProfileUpdateResult.EMAIL_EXISTS, service.updateCurrentProfile(
                    afterEmailChange.version(), afterEmailChange.fullName(), otherEmail,
                    afterEmailChange.address(), afterEmailChange.dateOfBirth(), afterEmailChange.gender()));
            assertEquals(newEmail, service.getCurrentProfile().orElseThrow().email(),
                    "email bị trùng phải bị từ chối và giữ nguyên email hiện tại trong DB");
        } finally {
            try (Connection connection = DatabaseConnection.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "DELETE FROM users WHERE user_id = ?")) {
                statement.setInt(1, otherUserId);
                statement.executeUpdate();
            }
        }
    }
}
