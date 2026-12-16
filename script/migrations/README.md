# Migration CSDL — Phase 1 (client-user)

Thư mục này dành cho **CSDL cũ đã có dữ liệu**. CSDL mới phải được tạo bằng
`script/schema.sql`, không chạy migration.

## Cách dùng

- CSDL mới: nạp `script/schema.sql` (file này đã gồm mọi thay đổi của Phase 1).
- CSDL cũ: chạy migration theo đúng thứ tự, mỗi file **một lần**:

```bash
mysql -u root chat_system < script/migrations/001_add_password_reset_tokens.sql
mysql -u root chat_system < script/migrations/002_add_users_version.sql
mysql -u root chat_system < script/migrations/003_replace_reset_tokens_with_pending_passwords.sql
```

Không chạy lại migration đã áp dụng. Trước khi chạy, nên sao lưu CSDL.

## Danh sách migration

| File | Thay đổi | Ghi chú |
|---|---|---|
| `001_add_password_reset_tokens.sql` | Tạo bảng `password_reset_tokens` | Dùng `CREATE TABLE IF NOT EXISTS` |
| `002_add_users_version.sql` | Thêm cột `users.version INT NOT NULL DEFAULT 0` | Dòng cũ tự nhận `version = 0` |
| `003_replace_reset_tokens_with_pending_passwords.sql` | Tạo `password_reset_requests` (pending BCrypt hash), bỏ `password_reset_tokens` | Token đang sống mất hiệu lực; người dùng xin cấp mật khẩu tạm mới |

## Kiểm tra nhanh sau khi chạy

```sql
SHOW TABLES LIKE 'password_reset_requests';
SHOW TABLES LIKE 'password_reset_tokens';
SHOW COLUMNS FROM users LIKE 'version';
```

## Môi trường đã kiểm thử

- MariaDB 10.11.19: đã chạy migration và integration test.
- MySQL 8.0: **chưa kiểm thử** trong môi trường của nhóm.
