-- ============================================================================
-- Migration 002: thêm cột users.version cho optimistic locking
--
-- Chạy MỘT LẦN trên CSDL đã có dữ liệu:
--   mysql -u root chat_system < script/migrations/002_add_users_version.sql
--
-- Ghi chú:
--   * Đã kiểm thử trên MariaDB 10.11.19.
--   * Chưa kiểm thử trên MySQL 8.0 trong môi trường của nhóm.
--   * Cột có DEFAULT 0 nên các dòng cũ tự nhận version = 0.
-- ============================================================================

ALTER TABLE users
    ADD COLUMN version INT NOT NULL DEFAULT 0
        COMMENT 'Phiên bản dòng, dùng optimistic locking khi sửa hồ sơ'
        AFTER gender;
