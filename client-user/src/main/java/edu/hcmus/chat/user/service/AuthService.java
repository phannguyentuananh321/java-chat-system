package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;

import java.time.LocalDate;

/**
 * Hợp đồng dịch vụ xác thực tài khoản dành riêng cho Phân hệ Người dùng (Thành viên B).
 */
public interface AuthService {

    boolean login(String username, String password);

    boolean register(String username, String password, String fullName, String email, String address, LocalDate dateOfBirth, GenderType gender);

    /**
     * Tạo token đặt lại mật khẩu và gửi cho email. Không đổi mật khẩu.
     *
     * @return true nếu email hợp lệ và token đã được gửi; false nếu bị rate limit
     * hoặc không gửi được (khi đó token vừa tạo bị vô hiệu hoá).
     */
    boolean requestPasswordReset(String email);

    /**
     * Xác minh token rồi đổi mật khẩu. Tiêu thụ token, đóng toàn bộ phiên và
     * cập nhật mật khẩu nằm trong cùng một transaction.
     */
    boolean confirmPasswordReset(String token, String newPassword);

    boolean changePassword(String username, String oldPassword, String newPassword);

    /**
     * @param currentSessionId phiên đang dùng, được giữ lại sau khi đổi mật khẩu
     */
    boolean changePassword(String username, String oldPassword, String newPassword, long currentSessionId);

    LogoutResult logout();

    LogoutResult logout(long sessionId);

    boolean touchSession();
}
