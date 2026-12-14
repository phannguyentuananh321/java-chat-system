package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.user.model.UserProfile;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Truy cập bảng {@code users}.
 *
 * <p>Quy ước: đọc trả {@link Optional#empty()} khi không tìm thấy, lỗi CSDL ném
 * {@link DataAccessException}, trùng UNIQUE ném {@link DuplicateKeyException}.</p>
 */
public interface UserDao {

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    /**
     * Đọc và khoá dòng người dùng trong transaction hiện tại.
     * Dùng khi cần kiểm tra rồi cập nhật mà không bị ghi đè đồng thời.
     */
    Optional<User> findByUsernameForUpdate(Connection connection, String username);

    Optional<User> findByIdForUpdate(Connection connection, int userId);

    /**
     * Đọc hồ sơ kèm {@code version}. Tự mở/đóng connection, dùng cho màn hình
     * chỉnh sửa hồ sơ.
     */
    Optional<UserProfile> findProfileById(int userId);

    /**
     * Đọc và khoá dòng hồ sơ trong transaction hiện tại. Connection do caller
     * quản lý; method này không đóng/commit/rollback.
     */
    Optional<UserProfile> findProfileByIdForUpdate(Connection connection, int userId);

    /**
     * Cập nhật hồ sơ theo optimistic locking.
     *
     * <p>Chỉ ghi khi {@code version} hiện tại bằng {@code expectedVersion};
     * khi ghi thành công, version tăng đúng 1. Email cố ý không nằm trong câu
     * UPDATE vì Phase 1 để read-only.</p>
     *
     * @return số dòng cập nhật được (1 nếu khớp version, 0 nếu không khớp
     * version hoặc user không tồn tại/đã xoá mềm)
     */
    int updateProfile(Connection connection, int userId, String fullName, String address,
                      LocalDate dateOfBirth, GenderType gender, int expectedVersion);

    void insertUser(User user, String passwordHash);

    /**
     * @return số dòng cập nhật được (0 nghĩa là user không tồn tại)
     */
    int updatePasswordByUserId(Connection connection, int userId, String passwordHash, boolean mustChangePassword);

    int updatePasswordByUserId(int userId, String passwordHash, boolean mustChangePassword);

    /** Ghi cặp khoá mã hoá (public key + private key đã mã hoá bằng mật khẩu) cho một tài khoản. */
    int updateUserKeys(int userId, String publicKey, String encryptedPrivateKey);

    /** Chỉ ghi lại private key đã mã hoá trong transaction hiện tại (dùng khi đổi mật khẩu). */
    int updateEncryptedPrivateKey(Connection connection, int userId, String encryptedPrivateKey);
}
