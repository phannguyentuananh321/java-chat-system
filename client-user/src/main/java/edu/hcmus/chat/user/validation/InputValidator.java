package edu.hcmus.chat.user.validation;

import java.util.regex.Pattern;

/**
 * Basic input validation shared by the UI and service layers.
 * This is not a full RFC validator: email only needs the common
 * `local@domain.tld` shape, enough to reject obviously malformed data
 * without rejecting common addresses.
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
