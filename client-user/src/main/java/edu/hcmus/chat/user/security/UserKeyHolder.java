package edu.hcmus.chat.user.security;

import javax.crypto.SecretKey;
import java.security.PrivateKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds the signed-in user's private key and unwrapped group keys
 * **in process memory only**; never written to DB or `SessionContext`.
 * Loaded on successful login (decrypting the private key with the password) and
 * cleared on logout or password change.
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

    public static void clearAll() {
        PRIVATE_KEYS.clear();
        GROUP_KEYS.clear();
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
