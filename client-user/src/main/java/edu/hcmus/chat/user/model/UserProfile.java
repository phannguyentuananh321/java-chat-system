package edu.hcmus.chat.user.model;

import edu.hcmus.chat.common.model.GenderType;

import java.time.LocalDate;

/**
 * User profile displayed/edited in the user subsystem.
 *
 * <p>Kept separate from {@code common.model.User} so as not to affect
 * {@code client-admin}. This record holds only the fields Phase 1 allows reading,
 * plus {@code version} for optimistic locking. Email is included here for
 * display and editing.</p>
 *
 * @param version row version in the {@code users} table at read time
 */
public record UserProfile(
        int userId,
        String username,
        String fullName,
        String email,
        String address,
        LocalDate dateOfBirth,
        GenderType gender,
        int version
) {
}
