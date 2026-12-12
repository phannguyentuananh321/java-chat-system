package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.session.SessionValidationResult;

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

    /**
     * Đóng một phiên cụ thể (dùng khi thu hồi phiên chạy nền). Chỉ xoá
     * {@code SessionContext} nếu {@code sessionId} vẫn là phiên hiện tại.
     */
    LogoutResult logout(long sessionId);

    /**
     * Chỉ kiểm tra trạng thái phiên, không cập nhật {@code last_seen_at}.
     * Dùng cho nhịp heartbeat khi người dùng không có hoạt động.
     */
    SessionValidationResult validateSession();

    /**
     * Như {@link #validateSession()} nhưng gắn với phiên {@code expectedSessionId}
     * tại thời điểm heartbeat bắt đầu. Nếu phiên hiện tại đã khác, trả
     * {@link SessionValidationResult#SUPERSEDED} và không đụng CSDL/state.
     */
    SessionValidationResult validateSession(long expectedSessionId);

    /**
     * Kiểm tra phiên rồi cập nhật {@code last_seen_at} nếu còn hợp lệ.
     * Heartbeat chỉ cập nhật last_seen, không đụng {@code login_at}, nên
     * absolute timeout 12 giờ không bị kéo dài.
     */
    SessionValidationResult touchSession();

    /**
     * Như {@link #touchSession()} nhưng gắn với một phiên cụ thể. Nếu phiên
     * hiện tại đã khác, trả {@link SessionValidationResult#SUPERSEDED}.
     */
    SessionValidationResult touchSession(long expectedSessionId);
}
