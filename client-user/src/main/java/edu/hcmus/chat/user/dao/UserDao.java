package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.User;

import java.sql.Connection;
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

    void insertUser(User user, String passwordHash);

    /**
     * @return số dòng cập nhật được (0 nghĩa là user không tồn tại)
     */
    int updatePasswordByUserId(Connection connection, int userId, String passwordHash, boolean mustChangePassword);

    int updatePasswordByUserId(int userId, String passwordHash, boolean mustChangePassword);
}
