package edu.hcmus.chat.user.validation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputValidatorTest {

    @Test
    void usernameLengthBoundaries() {
        assertFalse(InputValidator.isValidUsername("ab"), "2 ký tự: dưới giới hạn dưới 3");
        assertTrue(InputValidator.isValidUsername("abc"), "3 ký tự: đúng giới hạn dưới");
        assertTrue(InputValidator.isValidUsername("a".repeat(30)), "30 ký tự: đúng giới hạn trên");
        assertFalse(InputValidator.isValidUsername("a".repeat(31)), "31 ký tự: vượt giới hạn trên");
    }

    @Test
    void usernameAllowedAndForbiddenCharacters() {
        assertTrue(InputValidator.isValidUsername("alice_09"));
        assertFalse(InputValidator.isValidUsername("al ice"), "dấu cách không hợp lệ");
        assertFalse(InputValidator.isValidUsername("al-ice"), "dấu gạch ngang không thuộc quy tắc");
        assertFalse(InputValidator.isValidUsername("al.ice"), "dấu chấm không thuộc quy tắc");
        assertFalse(InputValidator.isValidUsername("người_dùng"), "chữ tiếng Việt không thuộc [A-Za-z0-9_]");
        assertFalse(InputValidator.isValidUsername(""));
        assertFalse(InputValidator.isValidUsername(null));
    }

    @Test
    void commonEmailsAreAccepted() {
        assertTrue(InputValidator.isValidEmail("alice@example.com"));
        assertTrue(InputValidator.isValidEmail("alice+tag@mail.hcmus.edu.vn"));
        assertTrue(InputValidator.isValidEmail("a@b.co"));
        assertTrue(InputValidator.isValidEmail("first_last-name@student-domain.edu.vn"));
    }

    @Test
    void reviewerListedCommonEmailFormsAreAccepted() {
        assertTrue(InputValidator.isValidEmail("user@gmail.com"));
        assertTrue(InputValidator.isValidEmail("first.last@gmail.com"));
        assertTrue(InputValidator.isValidEmail("user+tag@gmail.com"));
        assertTrue(InputValidator.isValidEmail("user@mail.example.com"));
        assertTrue(InputValidator.isValidEmail("user@my-company.com"));
        assertFalse(InputValidator.isValidEmail("user@"));
        assertFalse(InputValidator.isValidEmail("@example.com"));
        assertFalse(InputValidator.isValidEmail("user@domain"),
                "thiếu domain cấp cao theo quy ước hiện tại của project");
    }

    @Test
    void malformedEmailsAreRejected() {
        assertFalse(InputValidator.isValidEmail("alice.example.com"), "thiếu @");
        assertFalse(InputValidator.isValidEmail("alice@"), "thiếu domain");
        assertFalse(InputValidator.isValidEmail("alice@localhost"), "thiếu domain cấp cao (không có dấu chấm)");
        assertFalse(InputValidator.isValidEmail("@example.com"), "thiếu phần trước @");
        assertFalse(InputValidator.isValidEmail("alice @example.com"), "dấu cách không hợp lệ");
        assertFalse(InputValidator.isValidEmail(""));
        assertFalse(InputValidator.isValidEmail(null));
        assertFalse(InputValidator.isValidEmail("   "));
    }

    @Test
    void blankDetection() {
        assertTrue(InputValidator.isBlank(null));
        assertTrue(InputValidator.isBlank(""));
        assertTrue(InputValidator.isBlank("   "));
        assertFalse(InputValidator.isBlank("x"));
        assertFalse(InputValidator.isBlank(" alice "));
    }
}
