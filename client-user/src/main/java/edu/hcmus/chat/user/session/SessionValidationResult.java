package edu.hcmus.chat.user.session;

/**
 * Kết quả xác minh phiên đăng nhập với CSDL.
 *
 * <p>Bốn trạng thái được phân biệt rõ vì cách xử lý khác nhau:</p>
 * <ul>
 *   <li>{@link #VALID}: phiên tồn tại, chưa revoke, chưa idle/absolute timeout.</li>
 *   <li>{@link #EXPIRED}: chắc chắn không còn dùng được. Service đóng phiên
 *       trong CSDL nếu còn mở và xoá trạng thái đăng nhập cục bộ.</li>
 *   <li>{@link #UNVERIFIABLE}: không liên hệ được CSDL nên chưa biết phiên
 *       còn hiệu lực hay không. Không được coi là hợp lệ; caller phải thử lại
 *       và fail-safe sau một khoảng thời gian.</li>
 *   <li>{@link #SUPERSEDED}: kết quả thuộc một phiên không còn là phiên hiện
 *       tại (logout rồi đăng nhập phiên mới, hoặc worker nền hoàn thành muộn).
 *       Tuyệt đối không được dùng kết quả này để thay đổi trạng thái hiện tại.</li>
 * </ul>
 */
public enum SessionValidationResult {
    VALID,
    EXPIRED,
    UNVERIFIABLE,
    SUPERSEDED
}
