package edu.hcmus.chat.user.service;

/**
 * Gửi mật khẩu tạm thời ngẫu nhiên cho người dùng qua email đã đăng ký.
 *
 * <p>Khi mọi việc suôn sẻ, {@code SmtpEmailSender} gửi email thật trong
 * production; ở development chưa cấu hình SMTP, {@link OutboxEmailSender}
 * ghi mật khẩu tạm ra outbox cục bộ để kiểm thử mà không cần máy chủ thư.</p>
 */
public interface EmailSender {

    /**
     * @throws Exception khi không gửi được. Yêu cầu đặt lại mật khẩu tương
     *         ứng phải bị vô hiệu hoá để mật khẩu cũ vẫn dùng được.
     */
    void sendTemporaryPassword(String email, String temporaryPassword) throws Exception;
}
