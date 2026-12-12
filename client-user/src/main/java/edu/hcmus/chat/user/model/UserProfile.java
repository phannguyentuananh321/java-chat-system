package edu.hcmus.chat.user.model;

import edu.hcmus.chat.common.model.GenderType;

import java.time.LocalDate;

/**
 * Hồ sơ người dùng hiển thị/chỉnh sửa ở phân hệ người dùng.
 *
 * <p>Tách khỏi {@code common.model.User} để không ảnh hưởng tới
 * {@code client-admin}. Record này chỉ chứa các trường Phase 1 cho phép đọc,
 * cộng thêm {@code version} phục vụ optimistic locking. Email nằm ở đây để
 * hiển thị read-only, không phải để cập nhật.</p>
 *
 * @param version phiên bản dòng trong bảng {@code users} tại thời điểm đọc
 */
public record UserProfile(
        int userId,
        String username,
        String fullName,
        String email,
        String address,
        LocalDate dateOfBirth,
        GenderType gender,
        int version
) {
}
