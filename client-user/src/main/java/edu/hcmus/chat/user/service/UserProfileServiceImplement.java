package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.DuplicateKeyException;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.validation.InputValidator;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Personal-profile implementation with optimistic locking on {@code users.version}.
 *
 * <p>Update flow: open transaction, lock the row, check existence, compare version,
 * skip the write when data is unchanged, then UPDATE. Thanks to the pre-check,
 * a 0-row UPDATE after locking with a matching version is a genuine anomaly,
 * never "guessed" as success.</p>
 */
public class UserProfileServiceImplement implements UserProfileService {

    private static final Logger LOGGER = Logger.getLogger(UserProfileServiceImplement.class.getName());

    private static final int MAX_FULL_NAME_LENGTH = 100;
    private static final int MAX_ADDRESS_LENGTH = 255;

    private final UserDao userDao;
    private final TransactionManager transactionManager;
    private final Clock clock;

    public UserProfileServiceImplement() {
        this(new UserDaoImplement(), new JdbcTransactionManager(), Clock.systemDefaultZone());
    }

    public UserProfileServiceImplement(UserDao userDao, TransactionManager transactionManager, Clock clock) {
        this.userDao = userDao;
        this.transactionManager = transactionManager;
        this.clock = clock;
    }

    @Override
    public Optional<UserProfile> getCurrentProfile() {
        Integer userId = currentUserId();
        if (userId == null) {
            return Optional.empty();
        }
        // Database errors propagate (DataAccessException) instead of being merged
        // with "profile not found".
        return userDao.findProfileById(userId);
    }

    @Override
    public ProfileUpdateResult updateCurrentProfile(int expectedVersion,
                                                    String fullName,
                                                    String email,
                                                    String address,
                                                    LocalDate dateOfBirth,
                                                    GenderType gender) {
        Integer userId = currentUserId();
        if (userId == null) {
            return ProfileUpdateResult.NOT_AUTHENTICATED;
        }

        String normalizedName = fullName == null ? "" : fullName.trim();
        String normalizedEmail = email == null ? "" : email.trim();
        String normalizedAddress = address == null ? "" : address.trim();
        GenderType normalizedGender = gender == null ? GenderType.OTHER : gender;

        if (expectedVersion < 0
                || normalizedName.isEmpty()
                || normalizedName.length() > MAX_FULL_NAME_LENGTH
                || !InputValidator.isValidEmail(normalizedEmail)
                || normalizedAddress.length() > MAX_ADDRESS_LENGTH
                || (dateOfBirth != null && dateOfBirth.isAfter(LocalDate.now(clock)))) {
            return ProfileUpdateResult.INVALID_INPUT;
        }

        try {
            return transactionManager.inTransaction(connection -> {
                Optional<UserProfile> maybeCurrent =
                        userDao.findProfileByIdForUpdate(connection, userId);
                if (maybeCurrent.isEmpty()) {
                    return ProfileUpdateResult.NOT_FOUND;
                }

                UserProfile current = maybeCurrent.get();
                if (current.version() != expectedVersion) {
                    return ProfileUpdateResult.STALE_DATA;
                }

                // UPDATE always bumps the version, so unchanged profile data needs
                // no write; avoids a pointless bump and the ambiguity of
                // "0 rows = unchanged" at the DAO layer.
                if (isUnchanged(current, normalizedName, normalizedEmail, normalizedAddress, dateOfBirth, normalizedGender)) {
                    return ProfileUpdateResult.SUCCESS;
                }

                int rows = userDao.updateProfile(connection, userId, normalizedName, normalizedEmail, normalizedAddress,
                        dateOfBirth, normalizedGender, expectedVersion);
                if (rows == 1) {
                    return ProfileUpdateResult.SUCCESS;
                }

                // The row was locked and the version matched before UPDATE, so 0 rows is
                // anomalous. Re-read to tell concurrent deletion apart; anything else
                // is a technical error, not SUCCESS.
                Optional<UserProfile> after =
                        userDao.findProfileByIdForUpdate(connection, userId);
                if (after.isEmpty()) {
                    return ProfileUpdateResult.NOT_FOUND;
                }
                if (after.get().version() != expectedVersion) {
                    return ProfileUpdateResult.STALE_DATA;
                }

                LOGGER.warning("UPDATE hồ sơ trả về " + rows + " dòng dù version vẫn là "
                        + expectedVersion + " (user_id=" + userId + ")");
                return ProfileUpdateResult.DB_ERROR;
            });
        } catch (DuplicateKeyException e) {
            return ProfileUpdateResult.EMAIL_EXISTS;
        } catch (DataAccessException e) {
            LOGGER.log(Level.WARNING, "Lỗi CSDL khi cập nhật hồ sơ người dùng " + userId, e);
            return ProfileUpdateResult.DB_ERROR;
        }
    }

    private static boolean isUnchanged(UserProfile current, String fullName, String email, String address,
                                       LocalDate dateOfBirth, GenderType gender) {
        String currentAddress = current.address() == null ? "" : current.address().trim();
        String currentName = current.fullName() == null ? "" : current.fullName().trim();
        String currentEmail = current.email() == null ? "" : current.email().trim();
        return currentName.equals(fullName)
                && currentEmail.equalsIgnoreCase(email)
                && currentAddress.equals(address)
                && Objects.equals(current.dateOfBirth(), dateOfBirth)
                && Objects.equals(current.gender(), gender);
    }

    private static Integer currentUserId() {
        return SessionContext.isOperational() ? SessionContext.currentUserId() : null;
    }
}
