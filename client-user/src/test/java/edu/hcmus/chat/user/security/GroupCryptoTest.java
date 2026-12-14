package edu.hcmus.chat.user.security;

import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.security.PrivateKey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupCryptoTest {

    @Test
    void privateKeyRoundTripsWithCorrectPasswordOnly() throws Exception {
        var keyPair = GroupCrypto.generateUserKeyPair("password123");

        PrivateKey unlocked = GroupCrypto.unlockPrivateKey(keyPair.encryptedPrivateKeyBase64(), "password123");
        PrivateKey unlockedAgain = GroupCrypto.unlockPrivateKey(keyPair.encryptedPrivateKeyBase64(), "password123");

        assertEquals(java.util.Base64.getEncoder().encodeToString(unlocked.getEncoded()),
                java.util.Base64.getEncoder().encodeToString(unlockedAgain.getEncoded()),
                "mở khoá hai lần bằng cùng mật khẩu cho cùng một private key");
        assertThrows(Exception.class,
                () -> GroupCrypto.unlockPrivateKey(keyPair.encryptedPrivateKeyBase64(), "wrong-password"),
                "mật khẩu sai phải bị từ chối kiểm tra GCM tag");
    }

    @Test
    void groupKeyWrapUnwrapAndMessageRoundTrip() throws Exception {
        var memberKeys = GroupCrypto.generateUserKeyPair("member-password");
        PrivateKey memberPrivate = GroupCrypto.unlockPrivateKey(
                memberKeys.encryptedPrivateKeyBase64(), "member-password");
        SecretKey groupKey = GroupCrypto.generateGroupKey();

        String wrapped = GroupCrypto.wrapGroupKey(groupKey,
                GroupCrypto.decodePublicKey(memberKeys.publicKeyBase64()));
        SecretKey unwrapped = GroupCrypto.unwrapGroupKey(wrapped, memberPrivate);

        var encrypted = GroupCrypto.encryptMessage(groupKey, "hello mật khẩu nhóm");
        assertFalse(encrypted.ciphertextBase64().contains("hello"),
                "ciphertext không được chứa plaintext");
        assertEquals("hello mật khẩu nhóm",
                GroupCrypto.decryptMessage(unwrapped, encrypted.ciphertextBase64(), encrypted.nonceBase64()));
    }

    @Test
    void wrongGroupKeyAndTamperedCiphertextFailDecryption() throws Exception {
        SecretKey groupKey = GroupCrypto.generateGroupKey();
        SecretKey otherKey = GroupCrypto.generateGroupKey();
        var encrypted = GroupCrypto.encryptMessage(groupKey, "bí mật");

        assertThrows(Exception.class,
                () -> GroupCrypto.decryptMessage(otherKey, encrypted.ciphertextBase64(), encrypted.nonceBase64()),
                "khoá nhóm khác (ví dụ của thành viên đã bị xoá sau xoay khoá) không giải mã được tin mới");

        String tampered = (encrypted.ciphertextBase64().charAt(0) == 'A' ? 'B' : 'A')
                + encrypted.ciphertextBase64().substring(1);
        assertThrows(Exception.class,
                () -> GroupCrypto.decryptMessage(groupKey, tampered, encrypted.nonceBase64()),
                "ciphertext bị sửa phải thất bại kiểm tra GCM tag");
        assertNotEquals(encrypted.nonceBase64(),
                GroupCrypto.encryptMessage(groupKey, "bí mật").nonceBase64(),
                "mỗi tin nhắn dùng IV ngẫu nhiên riêng");
        assertTrue(GroupCrypto.generateGroupKey().getEncoded().length == 32);
    }
}
