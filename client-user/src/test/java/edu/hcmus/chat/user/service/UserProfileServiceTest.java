package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DuplicateKeyException;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.TransactionWork;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.session.SessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserProfileServiceTest {

    private static final int USER_ID = 7;
    private static final long SESSION_ID = 100L;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 1);

    private FakeStore store;
    private FakeTransactionManager transactionManager;
    private UserProfileServiceImplement service;

    @BeforeEach
    void setUp() {
        SessionContext.signOut();
        store = new FakeStore();
        store.profiles.put(USER_ID, new UserProfile(USER_ID, "an", "Nguyen Van An", "an@example.com",
                "TP. HCM", LocalDate.of(2000, 1, 1), GenderType.MALE, 3));
        transactionManager = new FakeTransactionManager();
        service = new UserProfileServiceImplement(new FakeUserDao(store), transactionManager, CLOCK);
        SessionContext.signIn(USER_ID, "an", SESSION_ID);
    }

    @AfterEach
    void tearDown() {
        SessionContext.signOut();
    }

    @Test
    void getCurrentProfileReturnsEmptyWhenSignedOut() {
        SessionContext.signOut();

        assertTrue(service.getCurrentProfile().isEmpty());
    }

    @Test
    void getCurrentProfileReturnsProfileOfSignedInUser() {
        assertEquals(3, service.getCurrentProfile().orElseThrow().version());
    }

    @Test
    void getCurrentProfilePropagatesDatabaseError() {
        store.failFind = true;

        assertThrows(DataAccessException.class, () -> service.getCurrentProfile());
    }

    @Test
    void updateReturnsNotAuthenticatedWhenSignedOut() {
        SessionContext.signOut();

        assertEquals(ProfileUpdateResult.NOT_AUTHENTICATED,
                service.updateCurrentProfile(3, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(0, store.updateCalls);
    }

    @Test
    void updateReturnsInvalidInputForBadArguments() {
        assertEquals(ProfileUpdateResult.INVALID_INPUT,
                service.updateCurrentProfile(3, "   ", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(ProfileUpdateResult.INVALID_INPUT,
                service.updateCurrentProfile(-1, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(ProfileUpdateResult.INVALID_INPUT,
                service.updateCurrentProfile(3, "Ten Moi", "an@example.com", "Ha Noi", TODAY.plusDays(1), GenderType.FEMALE));
        assertEquals(0, store.updateCalls);
    }

    @Test
    void updateReturnsNotFoundWhenProfileMissing() {
        store.profiles.clear();

        assertEquals(ProfileUpdateResult.NOT_FOUND,
                service.updateCurrentProfile(3, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(0, store.updateCalls);
        assertEquals(1, transactionManager.commits);
        assertEquals(0, transactionManager.rollbacks);
    }

    @Test
    void updateReturnsStaleDataWithoutWritingWhenVersionDiffers() {
        assertEquals(ProfileUpdateResult.STALE_DATA,
                service.updateCurrentProfile(2, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(0, store.updateCalls);
        assertEquals(3, store.profiles.get(USER_ID).version());
        // The transaction ends with a commit (read-only) to release the row lock.
        assertEquals(1, transactionManager.commits);
        assertEquals(0, transactionManager.rollbacks);
    }

    @Test
    void updatePersistsAndIncrementsVersion() {
        ProfileUpdateResult result = service.updateCurrentProfile(
                3, "  Tran Thi B  ", "an@example.com", "  Da Nang  ", LocalDate.of(1999, 5, 5), GenderType.FEMALE);

        assertEquals(ProfileUpdateResult.SUCCESS, result);
        assertEquals(1, store.updateCalls);
        assertEquals(1, transactionManager.commits);
        assertEquals(0, transactionManager.rollbacks);
        UserProfile saved = store.profiles.get(USER_ID);
        assertEquals("Tran Thi B", saved.fullName());
        assertEquals("Da Nang", saved.address());
        assertEquals(LocalDate.of(1999, 5, 5), saved.dateOfBirth());
        assertEquals(GenderType.FEMALE, saved.gender());
        assertEquals(4, saved.version());
    }

    @Test
    void updateEmailSucceedsAndBumpsVersion() {
        ProfileUpdateResult result = service.updateCurrentProfile(
                3, "Nguyen Van An", "new.an@example.com", "TP. HCM",
                LocalDate.of(2000, 1, 1), GenderType.MALE);

        assertEquals(ProfileUpdateResult.SUCCESS, result);
        assertEquals(1, store.updateCalls);
        UserProfile saved = store.profiles.get(USER_ID);
        assertEquals("new.an@example.com", saved.email());
        assertEquals(4, saved.version());
    }

    @Test
    void updateReturnsEmailExistsWhenDuplicate() {
        store.profiles.put(99, new UserProfile(99, "other", "Other User", "taken@example.com",
                "", null, GenderType.OTHER, 0));

        ProfileUpdateResult result = service.updateCurrentProfile(
                3, "Nguyen Van An", "taken@example.com", "TP. HCM",
                LocalDate.of(2000, 1, 1), GenderType.MALE);

        assertEquals(ProfileUpdateResult.EMAIL_EXISTS, result);
        assertEquals("an@example.com", store.profiles.get(USER_ID).email(),
                "email cũ giữ nguyên khi trùng email bị từ chối");
        assertEquals(3, store.profiles.get(USER_ID).version());
    }

    @Test
    void updateReturnsInvalidInputForBadEmail() {
        assertEquals(ProfileUpdateResult.INVALID_INPUT, service.updateCurrentProfile(
                3, "Nguyen Van An", "not-an-email", "TP. HCM",
                LocalDate.of(2000, 1, 1), GenderType.MALE));
        assertEquals(0, store.updateCalls);
    }

    @Test
    void updateWithIdenticalDataIsNoOpAndKeepsVersion() {
        ProfileUpdateResult result = service.updateCurrentProfile(
                3, "Nguyen Van An", "an@example.com", "TP. HCM", LocalDate.of(2000, 1, 1), GenderType.MALE);

        assertEquals(ProfileUpdateResult.SUCCESS, result);
        assertEquals(0, store.updateCalls);
        assertEquals(3, store.profiles.get(USER_ID).version());
        assertEquals(1, transactionManager.commits);
        assertEquals(0, transactionManager.rollbacks);
    }

    @Test
    void updateReturnsDbErrorWhenZeroRowsDespiteMatchingVersion() {
        store.updateRows = 0;

        assertEquals(ProfileUpdateResult.DB_ERROR,
                service.updateCurrentProfile(3, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(1, store.updateCalls);
        assertEquals(3, store.profiles.get(USER_ID).version());
    }

    @Test
    void updateReturnsDbErrorWhenDaoThrows() {
        store.failUpdate = true;

        assertEquals(ProfileUpdateResult.DB_ERROR,
                service.updateCurrentProfile(3, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(1, transactionManager.rollbacks);
        assertEquals(0, transactionManager.commits);
    }

    @Test
    void updateReturnsDbErrorWhenCommitFails() {
        transactionManager.failCommit = true;

        assertEquals(ProfileUpdateResult.DB_ERROR,
                service.updateCurrentProfile(3, "Ten Moi", "an@example.com", "Ha Noi", null, GenderType.FEMALE));
        assertEquals(0, transactionManager.commits);
        assertEquals(1, transactionManager.rollbacks);
    }

    // ------------------------------------------------------------- fakes

    private static final class FakeStore {
        final Map<Integer, UserProfile> profiles = new LinkedHashMap<>();
        int updateCalls;
        int updateRows = 1;
        boolean failFind;
        boolean failUpdate;
    }

    private static final class FakeUserDao implements UserDao {
        private final FakeStore store;

        FakeUserDao(FakeStore store) {
            this.store = store;
        }

        @Override
        public Optional<UserProfile> findProfileById(int userId) {
            if (store.failFind) {
                throw new DataAccessException("đọc hồ sơ lỗi");
            }
            return Optional.ofNullable(store.profiles.get(userId));
        }

        @Override
        public Optional<UserProfile> findProfileByIdForUpdate(Connection connection, int userId) {
            return findProfileById(userId);
        }

        @Override
        public int updateProfile(Connection connection, int userId, String fullName, String email, String address,
                                 LocalDate dateOfBirth, GenderType gender, int expectedVersion) {
            store.updateCalls++;
            if (store.failUpdate) {
                throw new DataAccessException("ghi hồ sơ lỗi");
            }
            UserProfile current = store.profiles.get(userId);
            if (current == null || current.version() != expectedVersion) {
                return 0;
            }
            for (UserProfile other : store.profiles.values()) {
                if (other.userId() != userId && other.email() != null
                        && other.email().equalsIgnoreCase(email)) {
                    throw new DuplicateKeyException("duplicate email");
                }
            }
            if (store.updateRows == 1) {
                store.profiles.put(userId, new UserProfile(userId, current.username(), fullName,
                        email, address, dateOfBirth, gender, expectedVersion + 1));
            }
            return store.updateRows;
        }

        @Override
        public Optional<User> findByUsername(String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<User> findByEmail(String email) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<User> findByUsernameForUpdate(Connection connection, String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<User> findByIdForUpdate(Connection connection, int userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertUser(User user, String passwordHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updatePasswordByUserId(Connection connection, int userId, String passwordHash,
                                          boolean mustChangePassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updatePasswordByUserId(int userId, String passwordHash, boolean mustChangePassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updateUserKeys(int userId, String publicKey, String encryptedPrivateKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updateEncryptedPrivateKey(Connection connection, int userId, String encryptedPrivateKey) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeTransactionManager implements TransactionManager {
        int commits;
        int rollbacks;
        boolean failCommit;

        @Override
        public <T> T inTransaction(TransactionWork<T> work) {
            T result;
            try {
                result = work.run(null);
            } catch (SQLException e) {
                rollbacks++;
                throw new DataAccessException("transaction lỗi", e);
            } catch (RuntimeException e) {
                rollbacks++;
                throw e;
            }

            if (failCommit) {
                rollbacks++;
                throw new DataAccessException("commit lỗi");
            }
            commits++;
            return result;
        }
    }
}
