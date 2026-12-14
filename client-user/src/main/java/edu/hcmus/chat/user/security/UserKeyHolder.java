package edu.hcmus.chat.user.security;

import javax.crypto.SecretKey;
import java.security.PrivateKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giữ khoá riêng của người dùng đã đăng nhập và các khoá nhóm đã giải bọc
 * **chỉ trong bộ nhớ của tiến trình**; không ghi xuống DB hay `SessionContext`.
 * Được nạp lúc đăng nhập thành công (giải mã private key bằng mật khẩu) và
 * xoá khi đăng xuất hoặc đổi mật khẩu.
 */
public final class UserKeyHolder {

    private static final Map<Integer, PrivateKey> PRIVATE_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, SecretKey> GROUP_KEYS = new ConcurrentHashMap<>();

    private UserKeyHolder() {
    }

    public static void putPrivateKey(int userId, PrivateKey privateKey) {
        PRIVATE_KEYS.put(userId, privateKey);
    }

    public static PrivateKey getPrivateKey(int userId) {
        return PRIVATE_KEYS.get(userId);
    }

    public static void putGroupKey(int userId, int conversationId, int keyVersion, SecretKey groupKey) {
        GROUP_KEYS.put(groupCacheKey(userId, conversationId, keyVersion), groupKey);
    }

    public static SecretKey getGroupKey(int userId, int conversationId, int keyVersion) {
        return GROUP_KEYS.get(groupCacheKey(userId, conversationId, keyVersion));
    }

    public static void clearUser(int userId) {
        PRIVATE_KEYS.remove(userId);
        String prefix = userId + "#";
        GROUP_KEYS.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private static String groupCacheKey(int userId, int conversationId, int keyVersion) {
        return userId + "#" + conversationId + "#" + keyVersion;
    }
}
