package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.model.UserProfile;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Dịch vụ hồ sơ của chính người đang đăng nhập.
 *
 * <p>Cố ý <b>không</b> nhận {@code userId} từ UI: service tự lấy id từ
 * {@link edu.hcmus.chat.user.session.SessionContext}. Nhờ vậy không có đường
 * nào để giao diện sửa hồ sơ của người khác.</p>
 */
public interface UserProfileService {

    /**
     * @return hồ sơ của người đang đăng nhập; rỗng nếu chưa đăng nhập hoặc tài
     * khoản không còn tồn tại
     * @throws DataAccessException khi không đọc được CSDL. Không nuốt lỗi
     * thành {@link Optional#empty()} để UI phân biệt "không có dữ liệu" với
     * "tải dữ liệu thất bại".
     */
    Optional<UserProfile> getCurrentProfile();

    /**
     * Cập nhật hồ sơ của người đang đăng nhập.
     *
     * @param expectedVersion version đã đọc được trước đó; phải truyền đúng
     *                        giá trị này để tránh ghi đè thay đổi của thiết bị khác
     */
    ProfileUpdateResult updateCurrentProfile(int expectedVersion,
                                             String fullName,
                                             String address,
                                             LocalDate dateOfBirth,
                                             GenderType gender);
}
