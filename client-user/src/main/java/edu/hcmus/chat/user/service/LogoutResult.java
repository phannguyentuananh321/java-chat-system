package edu.hcmus.chat.user.service;

/**
 * Kết quả đăng xuất.
 */
public enum LogoutResult {
    /** Đã đóng phiên trên CSDL. */
    SUCCESS,
    /**
     * CSDL lỗi khi đóng phiên. Phiên cục bộ vẫn được xoá; phiên trên máy chủ
     * sẽ tự hết hạn theo {@code SessionPolicy}.
     */
    LOCAL_SESSION_CLEARED_DB_ERROR
}
