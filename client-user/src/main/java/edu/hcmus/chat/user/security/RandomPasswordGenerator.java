package edu.hcmus.chat.user.security;

import java.security.SecureRandom;

/**
 * Generates a random temporary password for the password-reset flow.
 *
 * <p>Uses {@link SecureRandom} with an alphabet free of ambiguous characters
 * (0/O/1/I/l/o) so users can retype it from email accurately; always satisfies
 * {@code PasswordPolicy} (16 ASCII characters). The generated value is only used
 * to hash for database storage and to email; this class never logs it.</p>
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
