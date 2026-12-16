package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.dao.DataAccessException;
import edu.hcmus.chat.user.model.UserProfile;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Profile service for the currently signed-in user themself.
 *
 * <p>Deliberately takes <b>no</b> {@code userId} from the UI: the service reads the id from
 * {@link edu.hcmus.chat.user.session.SessionContext}. There is therefore no way
 * for the UI to edit someone else's profile.</p>
 */
public interface UserProfileService {

    /**
     * @return the signed-in user's profile; empty if signed out or the account
     * no longer exists
     * @throws DataAccessException when the database cannot be read. Never swallowed
     * into {@link Optional#empty()}, so the UI can tell "no data" from
     * "load failed".
     */
    Optional<UserProfile> getCurrentProfile();

    /**
     * Updates the signed-in user's profile.
     *
     * @param expectedVersion the version read earlier; must be passed back exactly
     *                        to avoid overwriting another device's changes
     */
    ProfileUpdateResult updateCurrentProfile(int expectedVersion,
                                             String fullName,
                                             String email,
                                             String address,
                                             LocalDate dateOfBirth,
                                             GenderType gender);
}
