package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.ui.DummyUserData;

import java.util.ArrayList;
import java.util.List;

/**
 * Sample-data FriendService implementation for Version 1.
 */
public class MockFriendService implements FriendService {

    @Override
    public List<DummyUserData.DummyFriend> getFriends() {
        return new ArrayList<>(DummyUserData.getDummyFriends());
    }

    @Override
    public List<DummyUserData.DummyFriendRequest> getFriendRequests() {
        return new ArrayList<>(DummyUserData.getDummyRequests());
    }

    @Override
    public boolean sendFriendRequest(String targetUsername) {
        return true;
    }

    @Override
    public boolean acceptFriendRequest(int requestId) {
        return true;
    }

    @Override
    public boolean rejectFriendRequest(int requestId) {
        return true;
    }

    @Override
    public boolean removeFriend(int friendId) {
        return true;
    }

    @Override
    public List<DummyUserData.DummyFriend> getFriends(String nameFilter) {
        return getFriends();
    }

    @Override
    public List<DummyUserData.DummyFriend> getOnlineFriends(String nameFilter) {
        return getFriends();
    }

    @Override
    public List<DummyUserData.DummyFriend> searchUsers(String query) {
        return getFriends();
    }

    @Override
    public List<DummyUserData.DummyFriendRequest> getFriendRequests(String nameFilter) {
        return getFriendRequests();
    }

    @Override
    public boolean blockUser(int targetUserId) {
        return true;
    }

    @Override
    public java.util.List<DummyUserData.DummyFriend> getBlockedUsers(String nameFilter) {
        return java.util.List.of();
    }

    @Override
    public boolean unblockUser(int targetUserId) {
        return true;
    }

    @Override
    public boolean reportSpam(int reportedUserId) {
        return true;
    }
}
