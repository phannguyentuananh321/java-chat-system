package edu.hcmus.chat.user.security;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Application-level end-to-end encryption for group chat:
 *
 * <ul>
 *   <li>Each account has an RSA-2048 key pair; the private key is encrypted with
 *       a key derived from the user's password (PBKDF2 + AES-GCM) before being stored,
 *       and is decrypted in memory only after a successful login.</li>
 *   <li>Each group has a versioned AES-256 symmetric key; the group key is
 *       wrapped with each member's public key (RSA-OAEP) and stored
 *       in `conversation_member_keys`. Adding/removing members rotates
 * the key to a new version.</li>
 *   <li>Messages are AES-GCM encrypted with a fresh random IV each; the server
 *       only stores and forwards ciphertext — no plaintext or group key
 * in plain form on the server after the client creates the group.</li>
 * </ul>
 *
 * <p>Known limitation: resetting the password by email destroys the old password (which was
 * the key that unlocks the private key), so the old private key becomes
 * unrecoverable — encrypted group history under the old key can no longer be read
 * and the next login generates a replacement key pair.
 * This is the inherent trade-off of E2EE without a key-recovery mechanism.</p>
 */
public final class GroupCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int RSA_KEY_BITS = 2048;
    private static final int PRIVATE_KEY_SALT_BYTES = 16;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int PBKDF2_ITERATIONS = 120_000;
    private static final int PBKDF2_KEY_BITS = 256;
    private static final String RSA_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";

    private GroupCrypto() {
    }

    public record UserKeyPair(String publicKeyBase64, String encryptedPrivateKeyBase64) {
    }

    public record EncryptedPayload(String ciphertextBase64, String nonceBase64) {
    }

    public static UserKeyPair generateUserKeyPair(String password) throws GeneralSecurityException {
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(RSA_KEY_BITS, RANDOM);
        KeyPair keyPair = generator.generateKeyPair();
        return new UserKeyPair(
                encodePublicKey(keyPair.getPublic()),
                encryptPrivateKey(keyPair.getPrivate(), password));
    }

    public static String encryptPrivateKey(PrivateKey privateKey, String password)
            throws GeneralSecurityException {
        byte[] salt = randomBytes(PRIVATE_KEY_SALT_BYTES);
        byte[] iv = randomBytes(GCM_IV_BYTES);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ciphertext = cipher.doFinal(privateKey.getEncoded());

        ByteBuffer packed = ByteBuffer.allocate(salt.length + iv.length + ciphertext.length);
        packed.put(salt).put(iv).put(ciphertext);
        return Base64.getEncoder().encodeToString(packed.array());
    }

    public static PrivateKey unlockPrivateKey(String encryptedPrivateKeyBase64, String password)
            throws GeneralSecurityException {
        byte[] packed = Base64.getDecoder().decode(encryptedPrivateKeyBase64);
        ByteBuffer buffer = ByteBuffer.wrap(packed);
        byte[] salt = new byte[PRIVATE_KEY_SALT_BYTES];
        byte[] iv = new byte[GCM_IV_BYTES];
        buffer.get(salt).get(iv);
        byte[] ciphertext = new byte[buffer.remaining()];
        buffer.get(ciphertext);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] privateKeyBytes = cipher.doFinal(ciphertext);
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(privateKeyBytes));
    }

    public static SecretKey generateGroupKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256, RANDOM);
        return generator.generateKey();
    }

    public static String wrapGroupKey(SecretKey groupKey, PublicKey memberPublicKey)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(RSA_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, memberPublicKey);
        return Base64.getEncoder().encodeToString(cipher.doFinal(groupKey.getEncoded()));
    }

    public static SecretKey unwrapGroupKey(String wrappedKeyBase64, PrivateKey memberPrivateKey)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(RSA_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, memberPrivateKey);
        byte[] keyBytes = cipher.doFinal(Base64.getDecoder().decode(wrappedKeyBase64));
        return new SecretKeySpec(keyBytes, "AES");
    }

    public static EncryptedPayload encryptMessage(SecretKey groupKey, String plaintext)
            throws GeneralSecurityException {
        byte[] iv = randomBytes(GCM_IV_BYTES);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, groupKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return new EncryptedPayload(
                Base64.getEncoder().encodeToString(ciphertext),
                Base64.getEncoder().encodeToString(iv));
    }

    public static String decryptMessage(SecretKey groupKey, String ciphertextBase64, String nonceBase64)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, groupKey,
                new GCMParameterSpec(GCM_TAG_BITS, Base64.getDecoder().decode(nonceBase64)));
        byte[] plaintext = cipher.doFinal(Base64.getDecoder().decode(ciphertextBase64));
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    public static String encodePublicKey(PublicKey publicKey) {
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }

    public static PublicKey decodePublicKey(String publicKeyBase64) throws GeneralSecurityException {
        byte[] encoded = Base64.getDecoder().decode(publicKeyBase64);
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
    }

    private static SecretKey deriveKey(String password, byte[] salt) throws GeneralSecurityException {
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS);
        byte[] encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        return new SecretKeySpec(encoded, "AES");
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
