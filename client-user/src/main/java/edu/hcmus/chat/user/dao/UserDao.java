package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.user.model.UserProfile;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Accesses the {@code users} table.
 *
 * <p>Convention: reads return {@link Optional#empty()} when nothing is found; DB errors throw
 * {@link DataAccessException}; UNIQUE violations throw {@link DuplicateKeyException}.</p>
 */
public interface UserDao {

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    /**
     * Reads and locks the user row inside the current transaction.
     * Used when a check-then-update must not be overwritten concurrently.
     */
    Optional<User> findByUsernameForUpdate(Connection connection, String username);

    Optional<User> findByIdForUpdate(Connection connection, int userId);

    /**
     * Reads the profile with its {@code version}. Opens/closes its own connection, for the
     * profile-editing screen.
     */
    Optional<UserProfile> findProfileById(int userId);

    /**
     * Reads and locks the profile row inside the current transaction. The caller owns
     * the connection; this method never closes/commits/rolls back.
     */
    Optional<UserProfile> findProfileByIdForUpdate(Connection connection, int userId);

    /**
     * Updates the profile using optimistic locking.
     *
     * <p>Writes only when the current {@code version} equals {@code expectedVersion};
     * on success the version increases by exactly 1. Email is part of the update;
     * a duplicate email surfaces as {@link DuplicateKeyException}.</p>
     *
     * @return rows updated (1 on version match, 0 on mismatch
     * or when the user does not exist/was soft-deleted)
     */
    int updateProfile(Connection connection, int userId, String fullName, String email, String address,
                      LocalDate dateOfBirth, GenderType gender, int expectedVersion);

    void insertUser(User user, String passwordHash);

    /**
     * @return rows updated (0 when the user does not exist)
     */
    int updatePasswordByUserId(Connection connection, int userId, String passwordHash, boolean mustChangePassword);

    int updatePasswordByUserId(int userId, String passwordHash, boolean mustChangePassword);

    /** Stores a user's encryption key pair (public key + password-encrypted private key). */
    int updateUserKeys(int userId, String publicKey, String encryptedPrivateKey);

    /** Rewrites only the encrypted private key inside the current transaction (used on password change). */
    int updateEncryptedPrivateKey(Connection connection, int userId, String encryptedPrivateKey);
}
