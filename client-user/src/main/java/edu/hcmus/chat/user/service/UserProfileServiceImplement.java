package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.TransactionManager;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.session.SessionContext;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Cài đặt hồ sơ cá nhân với optimistic locking trên {@code users.version}.
 *
 * <p>Luồng cập nhật: mở transaction, khoá dòng, kiểm tra tồn tại, so version,
 * bỏ qua ghi nếu dữ liệu không đổi, rồi mới UPDATE. Nhờ bước so sánh trước,
 * một UPDATE trả 0 dòng sau khi đã khoá và version khớp là bất thường thật sự,
 * không được "đoán" là thành công.</p>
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
        // Lỗi CSDL được truyền ra ngoài (DataAccessException) thay vì gộp
        // chung với "không tìm thấy hồ sơ".
        return userDao.findProfileById(userId);
    }

    @Override
    public ProfileUpdateResult updateCurrentProfile(int expectedVersion,
                                                    String fullName,
                                                    String address,
                                                    LocalDate dateOfBirth,
                                                    GenderType gender) {
        Integer userId = currentUserId();
        if (userId == null) {
            return ProfileUpdateResult.NOT_AUTHENTICATED;
        }

        String normalizedName = fullName == null ? "" : fullName.trim();
        String normalizedAddress = address == null ? "" : address.trim();
        GenderType normalizedGender = gender == null ? GenderType.OTHER : gender;

        if (expectedVersion < 0
                || normalizedName.isEmpty()
                || normalizedName.length() > MAX_FULL_NAME_LENGTH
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

                // UPDATE luôn tăng version nên nếu dữ liệu hồ sơ không đổi thì
                // không cần ghi; tránh tăng version vô ích và tránh nhập nhằng
                // "0 dòng = không đổi" ở tầng DAO.
                if (isUnchanged(current, normalizedName, normalizedAddress, dateOfBirth, normalizedGender)) {
                    return ProfileUpdateResult.SUCCESS;
                }

                int rows = userDao.updateProfile(connection, userId, normalizedName, normalizedAddress,
                        dateOfBirth, normalizedGender, expectedVersion);
                if (rows == 1) {
                    return ProfileUpdateResult.SUCCESS;
                }

                // Đã khoá dòng và version khớp trước khi UPDATE, nên 0 dòng là
                // bất thường. Đọc lại để phân biệt bị xoá đồng thời hay không,
                // còn lại coi là lỗi kỹ thuật, không phải SUCCESS.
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
        } catch (DataAccessException e) {
            LOGGER.log(Level.WARNING, "Lỗi CSDL khi cập nhật hồ sơ người dùng " + userId, e);
            return ProfileUpdateResult.DB_ERROR;
        }
    }

    private static boolean isUnchanged(UserProfile current, String fullName, String address,
                                       LocalDate dateOfBirth, GenderType gender) {
        String currentAddress = current.address() == null ? "" : current.address().trim();
        String currentName = current.fullName() == null ? "" : current.fullName().trim();
        return currentName.equals(fullName)
                && currentAddress.equals(address)
                && Objects.equals(current.dateOfBirth(), dateOfBirth)
                && Objects.equals(current.gender(), gender);
    }

    private static Integer currentUserId() {
        return SessionContext.isOperational() ? SessionContext.currentUserId() : null;
    }
}
