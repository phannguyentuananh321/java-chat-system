package edu.hcmus.chat.user.dao;

/**
 * Lỗi truy cập CSDL.
 *
 * <p>DAO đọc trả {@code Optional.empty()} khi không tìm thấy bản ghi, còn lỗi
 * kết nối / câu lệnh SQL được bọc trong exception này. Nhờ vậy tầng dịch vụ
 * phân biệt được "không có dữ liệu" với "CSDL đang lỗi".</p>
 */
public class DataAccessException extends RuntimeException {

    public DataAccessException(String message) {
        super(message);
    }

    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
