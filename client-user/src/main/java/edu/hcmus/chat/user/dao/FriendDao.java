package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.ui.DummyUserData.DummyFriend;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriendRequest;

import java.time.Instant;
import java.util.List;

public interface FriendDao {
    List<DummyFriend> findFriendsByUserId(int currentUserId, Instant onlineSince, String nameFilter);

    List<DummyFriendRequest> findPendingRequestsByReceiverId(int currentUserId, String nameFilter);

    List<DummyFriend> searchUsers(String query, int currentUserId, Instant onlineSince);

    Integer findUserIdByUsername(String username);

    boolean insertFriendRequest(int senderId, int receiverId);

    boolean acceptFriendRequest(int requestId, int currentUserId);

    boolean rejectFriendRequest(int requestId, int currentUserId);

    boolean deleteFriendship(int userId1, int userId2);

    boolean insertUserBlock(int blockerId, int blockedId);

    List<DummyFriend> findBlockedUsersByUserId(int blockerId, Instant onlineSince, String nameFilter);

    boolean deleteUserBlock(int blockerId, int blockedId);

    /** Rejects every pending request between the pair, in both directions. */
    boolean cancelPendingRequestsBetween(int userId1, int userId2);

    /** Atomically deletes the friendship, cancels pending requests both ways, and records the block. */
    boolean blockUserAtomic(int blockerId, int blockedId);
}
