package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.FriendDao;
import edu.hcmus.chat.user.dao.FriendDaoImplement;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriend;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriendRequest;

import java.util.List;

public class FriendServiceImplement implements FriendService {
    private final FriendDao friendDao = new FriendDaoImplement();

    private final int currentUserId = 2;

    @Override
    public List<DummyFriend> getFriends() {
        return friendDao.findFriendsByUserId(currentUserId);
    }

    @Override
    public List<DummyFriendRequest> getFriendRequests() {
        return friendDao.findPendingRequestsByReceiverId(currentUserId);
    }

    @Override 
    public boolean sendFriendRequest(String targetUsername) {
        if (targetUsername == null || targetUsername.trim().isEmpty()) {
            return false;
        }
        Integer targetId = friendDao.findUserIdByUsername(targetUsername.trim());
        if (targetId == null || targetId == currentUserId) {
            return false;
        }
        return friendDao.insertFriendRequest(currentUserId, targetId);
    }

    @Override
    public boolean acceptFriendRequest(int requestId) {
        return friendDao.acceptFriendRequest(requestId, currentUserId);
    }

    @Override
    public boolean rejectFriendRequest(int requestId) {
        return friendDao.rejectFriendRequest(requestId, currentUserId);
    }

    @Override
    public boolean removeFriend(int friendId) {
        return friendDao.deleteFriendship(currentUserId, friendId);
    }

    @Override 
    public boolean blockUser(int targetUserId) {
        if (targetUserId == currentUserId) {
            return false;
        }
        friendDao.deleteFriendship(currentUserId, targetUserId);
        return friendDao.insertUserBlock(currentUserId, targetUserId);
    }
}
