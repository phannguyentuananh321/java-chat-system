package edu.hcmus.chat.user.dao;

/**
 * Vi phạm ràng buộc UNIQUE (username hoặc email).
 *
 * <p>Tầng dịch vụ dựa vào exception này thay vì kiểm tra trước rồi mới ghi,
 * nhờ đó hai yêu cầu đồng thời cùng email vẫn chỉ một bản ghi được tạo.</p>
 */
public class DuplicateKeyException extends DataAccessException {

    public DuplicateKeyException(String message, Throwable cause) {
        super(message, cause);
    }
}
