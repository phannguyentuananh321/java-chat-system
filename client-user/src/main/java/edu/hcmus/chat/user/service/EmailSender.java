package edu.hcmus.chat.user.service;

/**
 * Gửi token đặt lại mật khẩu cho người dùng.
 *
 * <p>Phase 1 chưa gửi email thật; {@link OutboxEmailSender} ghi token ra
 * outbox cục bộ. Khi đội chốt thư viện SMTP, chỉ cần thay lớp này.</p>
 */
public interface EmailSender {

    /**
     * @throws Exception khi không gửi được. Token tương ứng phải bị vô hiệu hoá.
     */
    void sendResetToken(String email, String token) throws Exception;
}
