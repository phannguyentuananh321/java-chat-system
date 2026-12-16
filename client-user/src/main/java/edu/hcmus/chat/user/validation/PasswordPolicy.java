package edu.hcmus.chat.user.validation;

import java.nio.charset.StandardCharsets;

/**
 * Shared password policy for registration, password change and reset.
 * (see below)
 *
 * <p>Minimum length counts Unicode code points (not UTF-16 code
 * units as in {@code String.length()}), per NIST SP 800-63B: each
 * code point is one character, including supplementary characters like emoji. The value 8 is
 * the current project/rubric requirement, not a claim of meeting NIST's 15-character
 * baseline for single-factor passwords without MFA.</p>
 *
 * <p>Maximum length counts UTF-8 bytes because BCrypt processes at most 72 bytes
 * of input: longer passwords must be rejected explicitly, never silently
 * truncated (truncation would make two passwords differing only in the tail equivalent).
 * Passwords are always checked verbatim, never trimmed.</p>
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
