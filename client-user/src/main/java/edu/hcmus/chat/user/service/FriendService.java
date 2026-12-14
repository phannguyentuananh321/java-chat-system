package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.ui.DummyUserData;

import java.util.List;

/**
 * Friend management service contract for the User subsystem.
 *
 * <p>Every operation is based on the current login session's user
 * ({@code SessionContext}); when the session is unverified, methods
 * throw {@link IllegalStateException} instead of silently returning empty/false, so the UI
 * never mistakes it for no-data/a business failure.</p>
 */
public interface FriendService {

    List<DummyUserData.DummyFriend> getFriends();

    List<DummyUserData.DummyFriend> getFriends(String nameFilter);

    List<DummyUserData.DummyFriend> getOnlineFriends(String nameFilter);

    List<DummyUserData.DummyFriend> searchUsers(String query);

    List<DummyUserData.DummyFriendRequest> getFriendRequests();

    List<DummyUserData.DummyFriendRequest> getFriendRequests(String nameFilter);

    boolean sendFriendRequest(String targetUsername);

    boolean acceptFriendRequest(int requestId);

    boolean rejectFriendRequest(int requestId);

    boolean removeFriend(int friendId);

    boolean blockUser(int targetUserId);

    boolean reportSpam(int reportedUserId);
}
