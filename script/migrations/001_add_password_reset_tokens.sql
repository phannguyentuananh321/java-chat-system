-- ============================================================================
-- Migration 001: tạo bảng password_reset_tokens
--
-- Chạy MỘT LẦN trên CSDL cũ (CSDL mới thì dùng script/schema.sql):
--   mysql -u root chat_system < script/migrations/001_add_password_reset_tokens.sql
--
-- Ghi chú:
--   * Đã kiểm thử trên MariaDB 10.11.19.
--   * Chưa kiểm thử trên MySQL 8.0 trong môi trường của nhóm.
--   * CREATE TABLE IF NOT EXISTS giúp lệnh an toàn nếu bảng đã tồn tại,
--     nhưng vẫn không nên chạy lại migration đã áp dụng.
-- ============================================================================

CREATE TABLE IF NOT EXISTS password_reset_tokens (
    token_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    token_hash CHAR(64) NOT NULL,
    requested_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL,
    consumed_at TIMESTAMP NULL COMMENT 'Thời điểm dùng hoặc bị vô hiệu hoá',
    attempts INT NOT NULL DEFAULT 0,

    FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    UNIQUE KEY uk_password_reset_token_hash (token_hash),
    INDEX idx_reset_tokens_user_requested (user_id, requested_at),
    INDEX idx_reset_tokens_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
