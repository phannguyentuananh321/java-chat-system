package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.FriendDao;
import edu.hcmus.chat.user.dao.SpamReportDao;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionPolicy;
import edu.hcmus.chat.user.ui.DummyUserData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1 service-layer verification with fake DAOs: identity comes from
 * SessionContext (no more hardcoded user 2), unverified sessions must error
 * explicitly instead of silently returning empty/false, plus the spam condition.
 */
class FriendChatPhase1Test {

    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");

    private FakeFriendDao friendDao;
    private FakeSpamReportDao spamDao;
    private FakeChatDao chatDao;
    private FriendServiceImplement friendService;
    private ChatServiceImplement chatService;

    @BeforeEach
    void setUp() {
        SessionContext.signOut();
        friendDao = new FakeFriendDao();
        spamDao = new FakeSpamReportDao();
        chatDao = new FakeChatDao();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        friendService = new FriendServiceImplement(friendDao, spamDao, clock);
        chatService = new ChatServiceImplement(chatDao);
    }

    @AfterEach
    void tearDown() {
        SessionContext.signOut();
    }

    @Test
    void friendOperationsUseSessionIdentityNotHardcodedUser2() {
        SessionContext.signIn(7, "alice", 99L);
        friendDao.friends = List.of(new DummyUserData.DummyFriend(8, "bob", "Bob", "bob@example.com", true));

        var friends = friendService.getFriends();

        assertEquals(1, friends.size());
        assertEquals(7, friendDao.lastFindFriendsUserId.get());
        assertEquals(NOW.minus(SessionPolicy.PRESENCE_WINDOW), friendDao.lastOnlineSince.get(),
                "online phải xét trong cửa sổ hiện diện 3 phút, không dùng idle 30 phút");
    }

    @Test
    void sessionThatBecomesUnverifiableAlsoThrows() {
        SessionContext.signIn(7, "alice", 99L);
        SessionContext.markUnverifiable();

        assertThrows(IllegalStateException.class, () -> friendService.getFriends());
        assertThrows(IllegalStateException.class, () -> chatService.createOrOpenDirectConversation(8));
    }

    @Test
    void unverifiedSessionThrowsInsteadOfReturningEmptyData() {
        assertThrows(IllegalStateException.class, () -> friendService.getFriends());
        assertThrows(IllegalStateException.class, () -> friendService.sendFriendRequest("bob"));
        assertThrows(IllegalStateException.class, () -> chatService.getConversations());
        assertThrows(IllegalStateException.class, () -> chatService.sendMessage(1, "hi"));
    }

    @Test
    void searchUsersDelegatesQueryCurrentUserAndOnlineWindow() {
        SessionContext.signIn(7, "alice", 99L);
        friendDao.searchResults = List.of(
                new DummyUserData.DummyFriend(8, "bob", "Bob", "bob@example.com", true));

        var results = friendService.searchUsers("  bob  ");

        assertEquals(1, results.size());
        assertEquals("  bob  ", friendDao.lastSearchQuery.get());
        assertEquals(7, friendDao.lastSearchCurrentUserId.get());
        assertEquals(NOW.minus(SessionPolicy.PRESENCE_WINDOW), friendDao.lastSearchOnlineSince.get());
    }

    @Test
    void sendFriendRequestRejectsSelfAndUnknownWithoutInserting() {
        SessionContext.signIn(7, "alice", 99L);
        friendDao.userIdByUsername.put("alice", 7);

        assertFalse(friendService.sendFriendRequest("alice"), "tự gửi cho chính mình");
        assertFalse(friendService.sendFriendRequest("nobody"), "username không tồn tại");
        assertEquals(0, friendDao.insertCalls.get());
    }

    @Test
    void reportSpamRequiresMessageFromReportedUser() {
        SessionContext.signIn(7, "alice", 99L);

        spamDao.hasMessage = false;
        assertFalse(friendService.reportSpam(8), "chưa từng gửi tin nhắn nào thì không báo cáo được");
        assertEquals(0, spamDao.insertCalls.get());

        spamDao.hasMessage = true;
        assertTrue(friendService.reportSpam(8));
        assertEquals(1, spamDao.insertCalls.get());
        assertEquals(7, spamDao.lastReporterId.get());
        assertEquals(8, spamDao.lastReportedId.get());
    }

    @Test
    void chatOperationsUseSessionIdentityNotHardcodedUser2() {
        SessionContext.signIn(7, "alice", 99L);

        chatService.getConversations();
        chatService.getMessages(55);
        chatService.sendMessage(55, "hello");
        int conversationId = chatService.createOrOpenDirectConversation(8);

        assertEquals(42, conversationId);
        assertEquals(7, chatDao.lastConversationsUserId.get());
        assertEquals(7, chatDao.lastMessagesUserId.get());
        assertEquals(7, chatDao.lastInsertSenderId.get());
        assertEquals(7, chatDao.lastDirectUserA.get());
        assertEquals(8, chatDao.lastDirectUserB.get());
    }

    @Test
    void createGroupUsesSessionUserAsCreator() {
        SessionContext.signIn(7, "alice", 99L);

        assertTrue(chatService.createGroup("Nhóm học tập", List.of(8, 9), false));
        assertEquals(7, chatDao.lastGroupCreatorId.get());
    }

    @Test
    void createOrOpenDirectConversationRejectsSelfWithoutCallingDao() {
        SessionContext.signIn(7, "alice", 99L);

        assertEquals(0, chatService.createOrOpenDirectConversation(7));
        assertEquals(0, chatDao.directCalls.get());
    }

    private static final class FakeFriendDao implements FriendDao {
        List<DummyUserData.DummyFriend> friends = List.of();
        List<DummyUserData.DummyFriend> searchResults = List.of();
        final AtomicInteger lastFindFriendsUserId = new AtomicInteger(-1);
        final AtomicReference<Instant> lastOnlineSince = new AtomicReference<>();
        final AtomicReference<String> lastSearchQuery = new AtomicReference<>();
        final AtomicInteger lastSearchCurrentUserId = new AtomicInteger(-1);
        final AtomicReference<Instant> lastSearchOnlineSince = new AtomicReference<>();
        final java.util.Map<String, Integer> userIdByUsername = new java.util.HashMap<>();
        final AtomicInteger insertCalls = new AtomicInteger();

        @Override
        public List<DummyUserData.DummyFriend> findFriendsByUserId(int currentUserId, Instant onlineSince, String nameFilter) {
            lastFindFriendsUserId.set(currentUserId);
            lastOnlineSince.set(onlineSince);
            return friends;
        }

        @Override
        public List<DummyUserData.DummyFriendRequest> findPendingRequestsByReceiverId(int currentUserId, String nameFilter) {
            return List.of();
        }

        @Override
        public List<DummyUserData.DummyFriend> searchUsers(String query, int currentUserId, Instant onlineSince) {
            lastSearchQuery.set(query);
            lastSearchCurrentUserId.set(currentUserId);
            lastSearchOnlineSince.set(onlineSince);
            return searchResults;
        }

        @Override
        public Integer findUserIdByUsername(String username) {
            return userIdByUsername.get(username);
        }

        @Override
        public boolean insertFriendRequest(int senderId, int receiverId) {
            insertCalls.incrementAndGet();
            return true;
        }

        @Override
        public boolean acceptFriendRequest(int requestId, int currentUserId) {
            return true;
        }

        @Override
        public boolean rejectFriendRequest(int requestId, int currentUserId) {
            return true;
        }

        @Override
        public boolean deleteFriendship(int userId1, int userId2) {
            return true;
        }

        @Override
        public boolean insertUserBlock(int blockerId, int blockedId) {
            return true;
        }

        @Override
        public java.util.List<DummyUserData.DummyFriend> findBlockedUsersByUserId(
                int blockerId, java.time.Instant onlineSince, String nameFilter) {
            return java.util.List.of();
        }

        @Override
        public boolean deleteUserBlock(int blockerId, int blockedId) {
            return true;
        }

        @Override
        public boolean blockUserAtomic(int blockerId, int blockedId) {
            return true;
        }

        @Override
        public boolean cancelPendingRequestsBetween(int userId1, int userId2) {
            return true;
        }
    }

    private static final class FakeSpamReportDao implements SpamReportDao {
        volatile boolean hasMessage;
        final AtomicInteger insertCalls = new AtomicInteger();
        final AtomicInteger lastReporterId = new AtomicInteger(-1);
        final AtomicInteger lastReportedId = new AtomicInteger(-1);

        @Override
        public boolean hasMessageFromUserInSharedConversation(int reporterId, int reportedUserId) {
            return hasMessage;
        }

        @Override
        public boolean insertReport(int reporterId, int reportedUserId) {
            insertCalls.incrementAndGet();
            lastReporterId.set(reporterId);
            lastReportedId.set(reportedUserId);
            return true;
        }
    }

    private static final class FakeChatDao implements ChatDao {
        final AtomicInteger lastConversationsUserId = new AtomicInteger(-1);
        final AtomicInteger lastMessagesUserId = new AtomicInteger(-1);
        final AtomicInteger lastInsertSenderId = new AtomicInteger(-1);
        final AtomicInteger lastGroupCreatorId = new AtomicInteger(-1);
        final AtomicInteger lastDirectUserA = new AtomicInteger(-1);
        final AtomicInteger lastDirectUserB = new AtomicInteger(-1);
        final AtomicInteger directCalls = new AtomicInteger();

        @Override
        public List<DummyUserData.DummyContact> findConversationsByUserId(int userId, java.time.Instant onlineSince) {
            lastConversationsUserId.set(userId);
            return List.of();
        }

        @Override
        public List<DummyUserData.DummyMessage> findMessagesByConversationId(int conversationId, int userId) {
            lastMessagesUserId.set(userId);
            return List.of();
        }

        @Override
        public boolean insertMessage(int conversationId, int senderId, String content) {
            lastInsertSenderId.set(senderId);
            return true;
        }

        @Override
        public boolean createGroupConversation(String groupName, int creatorId, List<Integer> memberIds) {
            lastGroupCreatorId.set(creatorId);
            return true;
        }

        @Override
        public int createOrOpenDirectConversation(int userAId, int userBId) {
            directCalls.incrementAndGet();
            lastDirectUserA.set(userAId);
            lastDirectUserB.set(userBId);
            return 42;
        }

        @Override
        public java.util.List<Integer> findMemberUserIds(int conversationId) {
            return List.of(lastDirectUserA.get(), lastDirectUserB.get());
        }

        @Override
        public boolean clearHistory(int conversationId, int userId) {
            return true;
        }

        @Override
        public boolean deleteSelectedMessages(int conversationId, int userId, List<Long> messageIds) {
            return true;
        }

        @Override
        public java.util.List<edu.hcmus.chat.user.service.ChatService.MessageSearchHit> searchMessages(
                int userId, String query, Integer conversationId) {
            return List.of();
        }

        @Override
        public boolean renameGroup(int conversationId, int actorId, String newTitle) {
            return true;
        }

        @Override
        public boolean addGroupMembers(int conversationId, int actorId, List<Integer> newUserIds,
                                       java.util.Map<Integer, String> wrappedKeysForNewVersion) {
            return true;
        }

        @Override
        public boolean setGroupMemberAdmin(int conversationId, int actorId, int targetUserId, boolean admin) {
            return true;
        }

        @Override
        public boolean removeGroupMember(int conversationId, int actorId, int targetUserId,
                                         java.util.Map<Integer, String> wrappedKeysForNewVersion) {
            return true;
        }

        @Override
        public List<GroupMemberView> findGroupMembers(int conversationId) {
            return List.of();
        }

        @Override
        public EncryptionInfo findEncryptionInfo(int conversationId) {
            return new EncryptionInfo(false, 0);
        }

        @Override
        public String findPublicKeyByUserId(int userId) {
            return null;
        }

        @Override
        public String findWrappedGroupKey(int conversationId, int userId, int keyVersion) {
            return null;
        }

        @Override
        public boolean insertEncryptedMessage(int conversationId, int senderId, String ciphertextBase64,
                                              int keyVersion, String nonceBase64) {
            return true;
        }

        @Override
        public boolean createEncryptedGroupConversation(String groupName, int creatorId, List<Integer> memberIds,
                                                        java.util.Map<Integer, String> wrappedKeyByUserId) {
            return true;
        }

    }
}
