package edu.hcmus.chat.user.security;

import java.security.SecureRandom;

/**
 * Sinh mật khẩu tạm thời ngẫu nhiên cho luồng khởi tạo lại mật khẩu.
 *
 * <p>Dùng {@link SecureRandom} với bảng chữ không chứa ký tự dễ nhầm
 * (0/O/1/I/l/o) để người dùng nhập lại từ email chính xác và luôn thỏa
 * {@code PasswordPolicy} (16 ký tự ASCII). Giá trị sinh ra chỉ được dùng
 * để băm lưu DB và gửi qua email; lớp này không ghi log.</p>
 */
public final class RandomPasswordGenerator {

    private static final String ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    private static final int LENGTH = 16;

    private final SecureRandom random;

    public RandomPasswordGenerator() {
        this(new SecureRandom());
    }

    RandomPasswordGenerator(SecureRandom random) {
        this.random = random;
    }

    public String generate() {
        StringBuilder password = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            password.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return password.toString();
    }
}
