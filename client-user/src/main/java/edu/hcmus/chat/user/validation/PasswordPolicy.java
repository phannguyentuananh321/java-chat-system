package edu.hcmus.chat.user.validation;

import java.nio.charset.StandardCharsets;

/**
 * Chính sách mật khẩu dùng chung cho đăng ký, đổi mật khẩu và đặt lại mật
 * khẩu.
 *
 * <p>Độ dài tối thiểu tính bằng Unicode code points (không phải UTF-16 code
 * units như {@code String.length()}), theo hướng dẫn NIST SP 800-63B: mỗi
 * code point là một ký tự, kể cả ký tự supplementary như emoji. Giá trị 8 là
 * yêu cầu của project/rubric hiện tại, không tuyên bố đạt baseline 15 ký tự
 * của NIST cho mật khẩu đơn yếu tố khi chưa có MFA.</p>
 *
 * <p>Độ dài tối đa tính bằng UTF-8 bytes vì BCrypt chỉ xử lý tối đa 72 bytes
 * đầu vào: mật khẩu dài hơn phải bị từ chối tường minh chứ không được cắt
 * ngắn âm thầm (nếu cắt, hai mật khẩu khác nhau ở phần đuôi sẽ thành một).
 * Mật khẩu luôn được kiểm tra nguyên văn, không trim.</p>
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_BCRYPT_BYTES = 72;

    private PasswordPolicy() {
    }

    public static boolean isValid(String password) {
        if (password == null) {
            return false;
        }
        int codePoints = password.codePointCount(0, password.length());
        return codePoints >= MIN_LENGTH && !exceedsMaxBcryptBytes(password);
    }

    public static boolean exceedsMaxBcryptBytes(String password) {
        return password != null
                && password.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_BYTES;
    }
}
