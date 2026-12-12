package edu.hcmus.chat.user.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Sinh token đặt lại mật khẩu và băm token trước khi lưu CSDL.
 *
 * <p>Token thô chỉ được gửi cho người dùng qua email/outbox. CSDL chỉ giữ
 * SHA-256 hex, nên nếu lộ bảng token cũng không dùng lại được token.</p>
 */
public final class TokenUtil {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 16; // 128-bit

    private TokenUtil() {
    }

    /** Token ngẫu nhiên 128-bit, mã hoá Base64URL không padding. */
    public static String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Băm token thô thành chuỗi hex 64 ký tự để lưu CSDL. */
    public static String sha256Hex(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 luôn có trong mọi JVM; nếu thiếu thì không thể chạy an toàn
            throw new IllegalStateException("Không có thuật toán SHA-256", e);
        }
    }
}
