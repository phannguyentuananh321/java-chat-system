package edu.hcmus.chat.user.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordPolicyTest {

    @Test
    void sevenCharactersIsTooShort() {
        assertFalse(PasswordPolicy.isValid("abc1234"));
    }

    @Test
    void eightCharactersIsValid() {
        assertEquals(8, PasswordPolicy.MIN_LENGTH);
        assertTrue(PasswordPolicy.isValid("abc12345"));
    }

    @Test
    void longerThanEightIsValid() {
        assertTrue(PasswordPolicy.isValid("a much longer password 123"));
    }

    @Test
    void emptyAndNullAreInvalid() {
        assertFalse(PasswordPolicy.isValid(""));
        assertFalse(PasswordPolicy.isValid(null));
    }

    @Test
    void exactlySeventyTwoUtf8BytesIsValid() {
        assertEquals(72, PasswordPolicy.MAX_BCRYPT_BYTES);
        assertTrue(PasswordPolicy.isValid("a".repeat(72)));
    }

    @Test
    void seventyThreeUtf8BytesIsInvalid() {
        assertFalse(PasswordPolicy.isValid("a".repeat(73)));
        assertFalse(PasswordPolicy.isValid("a".repeat(80)));
        assertTrue(PasswordPolicy.exceedsMaxBcryptBytes("a".repeat(73)));
        assertFalse(PasswordPolicy.exceedsMaxBcryptBytes("a".repeat(72)));
    }

    @Test
    void supplementaryCharactersCountAsSingleCodePoints() {
        // Each U+1F600 emoji is 1 code point, 2 UTF-16 code units, 4 UTF-8 bytes.
        String sevenEmoji = "😀".repeat(7);
        String eightEmoji = "😀".repeat(8);

        assertEquals(14, sevenEmoji.length());
        assertFalse(PasswordPolicy.isValid(sevenEmoji),
                "7 emoji = 7 code points, chưa đạt tối thiểu dù String.length() = 14");
        assertTrue(PasswordPolicy.isValid(eightEmoji),
                "8 emoji = 8 code points và 32 byte UTF-8");
    }

    @Test
    void multibyteCharactersAreMeasuredInUtf8Bytes() {
        // U+00E9 (é) costs 2 UTF-8 bytes: 36 characters = exactly 72 bytes.
        assertTrue(PasswordPolicy.isValid("é".repeat(36)));
        assertFalse(PasswordPolicy.isValid("é".repeat(36) + "a"),
                "37 code points nhưng 73 byte UTF-8");

        // U+1EBF (ế) costs 3 UTF-8 bytes: 30 characters = 90 bytes despite only 30 code points.
        assertFalse(PasswordPolicy.isValid("ế".repeat(30)));
    }
}
