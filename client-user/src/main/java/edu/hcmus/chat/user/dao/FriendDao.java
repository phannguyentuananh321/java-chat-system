package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.ui.DummyUserData.DummyFriend;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriendRequest;

import java.util.List;

public interface FriendDao {
    List<DummyFriend> findFriendsByUserId(int currentUserId);
    List<DummyFriendRequest> findPendingRequestsByReceiverId(int currentUserId);
    Integer findUserIdByUsername(String username);
    boolean insertFriendRequest(int senderId, int receiverId);
    boolean acceptFriendRequest(int requestId, int currentUserId);
    boolean rejectFriendRequest(int requestId, int currentUserId);
    boolean deleteFriendship(int userId1, int userId2);
    boolean insertUserBlock(int blockerId, int blockedId);
}