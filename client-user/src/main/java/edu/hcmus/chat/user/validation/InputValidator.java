package edu.hcmus.chat.user.validation;

import java.util.regex.Pattern;

/**
 * Kiểm tra dữ liệu đầu vào cơ bản dùng chung cho tầng giao diện và tầng
 * nghiệp vụ. Đây không phải trình xác thực RFC đầy đủ: email chỉ cần dạng
 * thông dụng `local@domain.tld`, đủ để loại bỏ dữ liệu hiển nhiên sai mà
 * không từ chối các địa chỉ phổ biến.
 */
public final class InputValidator {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{3,30}$");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private InputValidator() {
    }

    public static boolean isValidUsername(String username) {
        return username != null && USERNAME_PATTERN.matcher(username).matches();
    }

    public static boolean isValidEmail(String email) {
        return email != null && EMAIL_PATTERN.matcher(email).matches();
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
