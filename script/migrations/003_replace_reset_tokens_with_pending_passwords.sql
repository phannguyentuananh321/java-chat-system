-- ============================================================================
-- Migration 003: thay reset token bằng yêu cầu mật khẩu tạm đang chờ kích hoạt
--
-- Chạy MỘT LẦN trên CSDL đã có dữ liệu và đã áp dụng 001–002:
--   mysql -u root chat_system < script/migrations/003_replace_reset_tokens_with_pending_passwords.sql
--
-- Ghi chú:
--   * Luồng mới sinh mật khẩu ngẫu nhiên, lưu BCrypt hash ở trạng thái chờ
--     kích hoạt trong bảng mới rồi gửi chính mật khẩu đó qua email; chỉ khi
--     gửi thành công mật khẩu mới mới được kích hoạt.
--   * Bảng cũ bị loại bỏ: các reset token đang sống mất hiệu lực sau khi
--     migration chạy, người dùng xin cấp mật khẩu tạm mới theo luồng mới.
--     Không chuyển đổi dữ liệu cũ vì token_hash là SHA-256 của token chứ
--     không phải hash của một mật khẩu đang chờ.
--   * Chưa kiểm thử trên MySQL 8.0 trong môi trường của nhóm; syntax dùng
--     chung của MariaDB/MySQL.
-- ============================================================================

CREATE TABLE IF NOT EXISTS password_reset_requests (
    request_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    pending_password_hash VARCHAR(255) NOT NULL COMMENT 'BCrypt hash của mật khẩu tạm đang chờ kích hoạt',
    requested_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    consumed_at TIMESTAMP NULL COMMENT 'Thời điểm kích hoạt hoặc bị vô hiệu hoá',

    FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    INDEX idx_reset_requests_user_requested (user_id, requested_at),
    INDEX idx_reset_requests_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

DROP TABLE IF EXISTS password_reset_tokens;
