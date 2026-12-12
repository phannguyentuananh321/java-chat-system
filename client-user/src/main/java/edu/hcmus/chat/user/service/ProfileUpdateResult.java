package edu.hcmus.chat.user.service;

/**
 * Kết quả cập nhật hồ sơ cá nhân.
 *
 * <p>Không dùng {@code boolean} vì UI cần phân biệt dữ liệu cũ, tài khoản
 * không còn tồn tại và lỗi CSDL để phản hồi đúng cho người dùng.</p>
 */
public enum ProfileUpdateResult {
    /** Đã lưu (hoặc dữ liệu gửi lên giống hệt dữ liệu hiện có). */
    SUCCESS,
    /** Dữ liệu nhập không hợp lệ (họ tên trống, ngày sinh ở tương lai, ...). */
    INVALID_INPUT,
    /** Chưa đăng nhập nên không xác định được hồ sơ cần sửa. */
    NOT_AUTHENTICATED,
    /** Người dùng không còn tồn tại hoặc đã bị xoá mềm. */
    NOT_FOUND,
    /** Bản ghi đã bị thay đổi bởi phiên/thiết bị khác. */
    STALE_DATA,
    /** Lỗi CSDL hoặc trạng thái bất thường khi ghi. */
    DB_ERROR
}
