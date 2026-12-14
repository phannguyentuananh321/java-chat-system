package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.FriendDao;
import edu.hcmus.chat.user.dao.FriendDaoImplement;
import edu.hcmus.chat.user.dao.SpamReportDao;
import edu.hcmus.chat.user.dao.SpamReportDaoImplement;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionPolicy;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriend;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriendRequest;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

public class FriendServiceImplement implements FriendService {
    private final FriendDao friendDao;
    private final SpamReportDao spamReportDao;
    private final Clock clock;

    public FriendServiceImplement() {
        this(new FriendDaoImplement(), new SpamReportDaoImplement(), Clock.systemUTC());
    }

    FriendServiceImplement(FriendDao friendDao, SpamReportDao spamReportDao, Clock clock) {
        this.friendDao = Objects.requireNonNull(friendDao, "friendDao");
        this.spamReportDao = Objects.requireNonNull(spamReportDao, "spamReportDao");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private int requireCurrentUserId() {
        Integer currentUserId = SessionContext.currentUserId();
        if (!SessionContext.isOperational() || currentUserId == null) {
            throw new IllegalStateException("Phiên đăng nhập chưa được xác minh");
        }
        return currentUserId;
    }

    private Instant onlineSince() {
        return clock.instant().minus(SessionPolicy.PRESENCE_WINDOW);
    }

    @Override
    public List<DummyFriend> getFriends() {
        return getFriends(null);
    }

    @Override
    public List<DummyFriend> getFriends(String nameFilter) {
        return friendDao.findFriendsByUserId(requireCurrentUserId(), onlineSince(), nameFilter);
    }

    @Override
    public List<DummyFriend> getOnlineFriends(String nameFilter) {
        return getFriends(nameFilter).stream()
                .filter(DummyFriend::isOnline)
                .collect(Collectors.toList());
    }

    @Override
    public List<DummyFriend> searchUsers(String query) {
        int currentUserId = requireCurrentUserId();
        if (query == null || query.trim().isEmpty()) {
            return List.of();
        }
        return friendDao.searchUsers(query, currentUserId, onlineSince());
    }

    @Override
    public List<DummyFriendRequest> getFriendRequests() {
        return getFriendRequests(null);
    }

    @Override
    public List<DummyFriendRequest> getFriendRequests(String nameFilter) {
        return friendDao.findPendingRequestsByReceiverId(requireCurrentUserId(), nameFilter);
    }

    @Override
    public boolean sendFriendRequest(String targetUsername) {
        int currentUserId = requireCurrentUserId();
        if (targetUsername == null || targetUsername.trim().isEmpty()) {
            return false;
        }
        Integer targetId = friendDao.findUserIdByUsername(targetUsername.trim());
        if (targetId == null || targetId == currentUserId) {
            return false;
        }
        // The both-directions block guard lives in DAO SQL (independent of the UI).
        return friendDao.insertFriendRequest(currentUserId, targetId);
    }

    @Override
    public boolean acceptFriendRequest(int requestId) {
        return friendDao.acceptFriendRequest(requestId, requireCurrentUserId());
    }

    @Override
    public boolean rejectFriendRequest(int requestId) {
        return friendDao.rejectFriendRequest(requestId, requireCurrentUserId());
    }

    @Override
    public boolean removeFriend(int friendId) {
        return friendDao.deleteFriendship(requireCurrentUserId(), friendId);
    }

    @Override
    public boolean blockUser(int targetUserId) {
        int currentUserId = requireCurrentUserId();
        if (targetUserId == currentUserId) {
            return false;
        }
        friendDao.deleteFriendship(currentUserId, targetUserId);
        friendDao.cancelPendingRequestsBetween(currentUserId, targetUserId);
        return friendDao.insertUserBlock(currentUserId, targetUserId);
    }

    @Override
    public List<DummyFriend> getBlockedUsers(String nameFilter) {
        return friendDao.findBlockedUsersByUserId(requireCurrentUserId(), onlineSince(), nameFilter);
    }

    @Override
    public boolean unblockUser(int targetUserId) {
        int currentUserId = requireCurrentUserId();
        if (targetUserId == currentUserId) {
            return false;
        }
        return friendDao.deleteUserBlock(currentUserId, targetUserId);
    }

    @Override
    public boolean reportSpam(int reportedUserId) {
        int currentUserId = requireCurrentUserId();
        if (reportedUserId == currentUserId) {
            return false;
        }
        if (!spamReportDao.hasMessageFromUserInSharedConversation(currentUserId, reportedUserId)) {
            return false;
        }
        return spamReportDao.insertReport(currentUserId, reportedUserId);
    }
}
