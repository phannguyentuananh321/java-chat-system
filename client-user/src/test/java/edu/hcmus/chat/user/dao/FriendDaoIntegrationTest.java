package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.ui.DummyUserData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FriendDao/SpamReportDao integration test against a real MariaDB: the 3-minute
 * online window on `last_seen_at`, search excluding the correct block direction,
 * rejecting requests while blocked, and the spam-report condition.
 *
 * <p>Runs only when {@code CHAT_IT_DB=true}.</p>
 */
class FriendDaoIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();
    private final FriendDao friendDao = new FriendDaoImplement();
    private final SpamReportDao spamReportDao = new SpamReportDaoImplement();
    private final ChatDao chatDao = new ChatDaoImplement();
    private final SessionDao sessionDao = new SessionDaoImplement();

    private final List<Integer> createdUserIds = new ArrayList<>();
    private final List<Integer> createdConversationIds = new ArrayList<>();
    private int counter;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("CHAT_IT_DB")),
                "Bỏ qua integration test: đặt CHAT_IT_DB=true để chạy");
    }

    @AfterEach
    void tearDown() {
        if (createdUserIds.isEmpty()) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            for (int userId : createdUserIds) {
                execute(connection, "DELETE FROM spam_reports WHERE reporter_user_id = ? OR reported_user_id = ?", userId, userId);
                execute(connection, "DELETE FROM friend_requests WHERE sender_id = ? OR receiver_id = ?", userId, userId);
                execute(connection, "DELETE FROM user_blocks WHERE blocker_user_id = ? OR blocked_user_id = ?", userId, userId);
                execute(connection, "DELETE FROM friendships WHERE user_low_id = ? OR user_high_id = ?", userId, userId);
            }
            for (int conversationId : createdConversationIds) {
                execute(connection, "DELETE FROM conversations WHERE conversation_id = ?", conversationId);
            }
            for (int userId : createdUserIds) {
                execute(connection, "DELETE FROM user_sessions WHERE user_id = ?", userId);
                execute(connection, "DELETE FROM users WHERE user_id = ?", userId);
            }
        } catch (SQLException e) {
            throw new AssertionError("Không dọn được dữ liệu integration test", e);
        }
    }

    @Test
    void onlineStatusUsesThreeMinuteLastSeenWindow() {
        int me = createUser("Me");
        int recent = createUser("Recent Friend");
        int stale = createUser("Stale Friend");
        insertFriendship(me, recent);
        insertFriendship(me, stale);
        sessionDao.createSession(recent, Instant.now().minus(Duration.ofMinutes(1)));
        sessionDao.createSession(stale, Instant.now().minus(Duration.ofMinutes(10)));

        Instant onlineSince = Instant.now().minus(Duration.ofMinutes(3));
        Map<Integer, Boolean> onlineById = friendDao.findFriendsByUserId(me, onlineSince, null).stream()
                .collect(Collectors.toMap(DummyUserData.DummyFriend::userId, DummyUserData.DummyFriend::isOnline));

        assertEquals(Boolean.TRUE, onlineById.get(recent), "last_seen 1 phút trước là online");
        assertEquals(Boolean.FALSE, onlineById.get(stale), "last_seen 10 phút trước là offline dù session chưa đóng");
    }

    @Test
    void searchUsersFindsByNameAndExcludesSelfDeletedAndPeopleWhoBlockedMe() {
        int me = createUser("Searcher Me");
        int target = createUser("Searcher Target");
        int blockedByMe = createUser("Searcher BlockedByMe");
        int blockerOfMe = createUser("Searcher BlockerOfMe");
        int deleted = createUser("Searcher Deleted");
        friendDao.insertUserBlock(me, blockedByMe);
        friendDao.insertUserBlock(blockerOfMe, me);
        softDelete(deleted);

        List<DummyUserData.DummyFriend> results =
                friendDao.searchUsers("searcher", me, Instant.now().minus(Duration.ofMinutes(3)));
        var resultIds = results.stream().map(DummyUserData.DummyFriend::userId).collect(Collectors.toSet());

        assertTrue(resultIds.contains(target), "tìm thấy theo một phần họ tên, không phân biệt hoa thường");
        assertTrue(resultIds.contains(blockedByMe),
                "người mình đã block vẫn tìm thấy (chỉ chiều ngược bị loại trừ)");
        assertFalse(resultIds.contains(blockerOfMe), "không thấy người đã block mình");
        assertFalse(resultIds.contains(deleted), "loại trừ tài khoản đã xoá");
        assertFalse(resultIds.contains(me), "loại trừ chính mình");
    }

    @Test
    void friendRequestIsRejectedWhenBlockExistsInEitherDirection() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int carol = createUser("Carol");
        int dave = createUser("Dave");
        friendDao.insertUserBlock(alice, bob);

        assertFalse(friendDao.insertFriendRequest(bob, alice),
                "người bị block không gửi lại được lời mời (chiều bị block -> người block)");
        assertFalse(friendDao.insertFriendRequest(alice, bob),
                "chiều ngược cũng bị chặn ở tầng DAO");

        assertTrue(friendDao.insertFriendRequest(carol, alice));
        assertFalse(friendDao.insertFriendRequest(carol, alice), "lời mời chờ trùng không được tạo lần hai");

        insertFriendship(alice, dave);
        assertFalse(friendDao.insertFriendRequest(alice, dave), "đã là bạn bè thì không tạo lời mời mới");
    }

    @Test
    void spamReportRequiresMessageSentByReportedUserInSharedConversation() {
        int reporter = createUser("Reporter");
        int reported = createUser("Reported");
        int silent = createUser("Silent");

        assertFalse(spamReportDao.hasMessageFromUserInSharedConversation(reporter, reported),
                "chưa từng trò chuyện thì không báo cáo được");

        int conversationId = chatDao.createOrOpenDirectConversation(reporter, reported);
        assertTrue(conversationId > 0);
        createdConversationIds.add(conversationId);
        assertEquals(conversationId, chatDao.createOrOpenDirectConversation(reported, reporter),
                "mở lại hội thoại 1-1 phải trả cùng một hội thoại");

        chatDao.insertMessage(conversationId, reported, "tin nhắn từ người bị báo cáo");
        assertTrue(spamReportDao.hasMessageFromUserInSharedConversation(reporter, reported),
                "người bị báo cáo từng gửi tin trong hội thoại chung thì báo cáo hợp lệ");

        int oneWayConversationId = chatDao.createOrOpenDirectConversation(reporter, silent);
        createdConversationIds.add(oneWayConversationId);
        chatDao.insertMessage(oneWayConversationId, reporter, "chỉ người báo cáo gửi");
        assertFalse(spamReportDao.hasMessageFromUserInSharedConversation(reporter, silent),
                "chỉ người báo cáo gửi mà đối phương chưa phản hồi thì không báo cáo được");
        assertTrue(spamReportDao.insertReport(reporter, reported));
    }

    @Test
    void spamReportAcceptsMessageSentInSharedGroupConversation() {
        int reporter = createUser("Group Reporter");
        int reported = createUser("Group Spammer");
        int silent = createUser("Group Silent");

        assertTrue(chatDao.createGroupConversation("Spam group", reporter, List.of(reported, silent)));
        int groupId = chatDao.findConversationsByUserId(
                        reporter, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.name().equals("Spam group"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(groupId);

        chatDao.insertMessage(groupId, reported, "spam in group");
        assertTrue(spamReportDao.hasMessageFromUserInSharedConversation(reporter, reported),
                "a message in a shared group counts as report evidence");
        assertTrue(spamReportDao.insertReport(reporter, reported));
        assertTrue(spamReportDao.insertReport(reporter, reported),
                "reporting again while OPEN is an idempotent success, not a failure");
        assertFalse(spamReportDao.hasMessageFromUserInSharedConversation(reporter, silent),
                "a group member who never sent anything still cannot be reported");

        // Plain group: a message sent before the reporter joined is visible
        // history now, so it counts as evidence (picker and DAO agree).
        int lateReporter = createUser("Late Reporter");
        int earlySpammer = createUser("Early Spammer");
        assertTrue(chatDao.createGroupConversation("Plain prejoin group", earlySpammer, List.of(silent)));
        int plainGroupId = chatDao.findConversationsByUserId(
                        earlySpammer, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.name().equals("Plain prejoin group"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(plainGroupId);
        assertTrue(chatDao.insertMessage(plainGroupId, earlySpammer, "early plain spam"));
        assertTrue(chatDao.addGroupMembers(plainGroupId, earlySpammer, List.of(lateReporter), java.util.Map.of()));
        assertTrue(spamReportDao.hasMessageFromUserInSharedConversation(lateReporter, earlySpammer),
                "plain-group pre-join messages are visible history and valid evidence");
    }

    @Test
    void acceptRejectAndUnfriendUpdateDatabaseCorrectly() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int carol = createUser("Carol");

        assertTrue(friendDao.insertFriendRequest(bob, alice));
        int bobRequestId = friendDao.findPendingRequestsByReceiverId(alice, null).get(0).requestId();

        assertFalse(friendDao.acceptFriendRequest(bobRequestId, carol),
                "chỉ người nhận mới chấp nhận được lời mời");
        assertTrue(friendDao.acceptFriendRequest(bobRequestId, alice));
        assertFalse(friendDao.acceptFriendRequest(bobRequestId, alice),
                "lời mời đã xử lý không chấp nhận lần hai");
        assertTrue(friendDao.findFriendsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3)), null).stream()
                .anyMatch(f -> f.userId() == bob), "chấp nhận xong phải thành bạn bè trong DB");

        assertTrue(friendDao.insertFriendRequest(carol, alice));
        int carolRequestId = friendDao.findPendingRequestsByReceiverId(alice, null).get(0).requestId();
        assertTrue(friendDao.rejectFriendRequest(carolRequestId, alice));
        assertTrue(friendDao.findPendingRequestsByReceiverId(alice, null).isEmpty(),
                "từ chối xong không còn lời mời chờ");
        assertFalse(friendDao.rejectFriendRequest(carolRequestId, alice));

        assertTrue(friendDao.deleteFriendship(alice, bob), "huỷ kết bạn xoá dòng friendship");
        assertFalse(friendDao.deleteFriendship(alice, bob), "xoá lần hai không còn dòng nào");
        assertTrue(friendDao.findFriendsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3)), null).isEmpty());
    }

    @Test
    void friendRequestCanBeResentAfterUnfriendAndAfterRejection() {
        int alice = createUser("Resend Alice");
        int bob = createUser("Resend Bob");
        int carol = createUser("Resend Carol");

        // Alice -> Bob, Bob accepts, Alice unfriends: sending again must work
        // (no block was ever created, and the old ACCEPTED row must not block it).
        assertTrue(friendDao.insertFriendRequest(alice, bob));
        int firstRequestId = friendDao.findPendingRequestsByReceiverId(bob, null).get(0).requestId();
        assertTrue(friendDao.acceptFriendRequest(firstRequestId, bob));
        assertTrue(friendDao.deleteFriendship(alice, bob));

        assertTrue(friendDao.insertFriendRequest(alice, bob),
                "sau khi huỷ kết bạn phải gửi lại lời mời được");
        assertFalse(friendDao.insertFriendRequest(alice, bob),
                "lời mời đang chờ thì không gửi trùng lần hai");
        int resentRequestId = friendDao.findPendingRequestsByReceiverId(bob, null).get(0).requestId();
        assertEquals(firstRequestId, resentRequestId,
                "dòng lời mời của cặp có thứ tự được kích hoạt lại thay vì tạo mới");
        assertTrue(friendDao.acceptFriendRequest(resentRequestId, bob));
        assertTrue(friendDao.findFriendsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3)), null).stream()
                .anyMatch(f -> f.userId() == bob), "chấp nhận lần hai phải thành bạn bè trở lại");

        // Carol -> Alice, Alice rejects: Carol can send again afterwards.
        assertTrue(friendDao.insertFriendRequest(carol, alice));
        int carolRequestId = friendDao.findPendingRequestsByReceiverId(alice, null).get(0).requestId();
        assertTrue(friendDao.rejectFriendRequest(carolRequestId, alice));
        assertTrue(friendDao.insertFriendRequest(carol, alice),
                "bị từ chối vẫn phải gửi lại được lời mời");
        assertEquals(carolRequestId,
                friendDao.findPendingRequestsByReceiverId(alice, null).get(0).requestId());
    }

    @Test
    void unblockingAllowsRequestsAgainWithoutRestoringFriendship() {
        int alice = createUser("Block Alice");
        int bob = createUser("Block Bob");

        // Become friends first, then Alice blocks Bob (service-level block:
        // friendship deleted + block row inserted).
        assertTrue(friendDao.insertFriendRequest(alice, bob));
        int requestId = friendDao.findPendingRequestsByReceiverId(bob, null).get(0).requestId();
        assertTrue(friendDao.acceptFriendRequest(requestId, bob));
        assertTrue(friendDao.deleteFriendship(alice, bob));
        assertTrue(friendDao.insertUserBlock(alice, bob));

        assertTrue(friendDao.findBlockedUsersByUserId(
                        alice, Instant.now().minus(Duration.ofMinutes(3)), null).stream()
                .anyMatch(f -> f.userId() == bob), "tab Đã chặn phải liệt kê được người đã chặn");
        assertFalse(friendDao.insertFriendRequest(alice, bob), "đang chặn: không gửi lời mời được");
        assertFalse(friendDao.insertFriendRequest(bob, alice), "đang chặn: chiều ngược cũng không được");

        assertTrue(friendDao.deleteUserBlock(alice, bob), "gỡ chặn phải xoá được dòng block");
        assertFalse(friendDao.deleteUserBlock(alice, bob), "gỡ chặn lần hai không còn gì để xoá");
        assertTrue(friendDao.findBlockedUsersByUserId(
                        alice, Instant.now().minus(Duration.ofMinutes(3)), null).isEmpty());
        assertTrue(friendDao.findFriendsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3)), null).isEmpty(),
                "gỡ chặn không khôi phục tình bạn cũ đã bị xoá khi chặn");

        assertTrue(friendDao.insertFriendRequest(bob, alice),
                "sau khi gỡ chặn, hai bên kết bạn lại từ đầu được");
    }

    @Test
    void blockingCancelsPendingRequestsAndAcceptAfterBlockFails() throws Exception {
        int alice = createUser("Guard Alice");
        int bob = createUser("Guard Bob");

        assertTrue(friendDao.insertFriendRequest(bob, alice));
        int requestId = friendDao.findPendingRequestsByReceiverId(alice, null).get(0).requestId();

        // Service-level block sequence: unfriend + cancel pendings + insert block.
        friendDao.deleteFriendship(alice, bob);
        assertTrue(friendDao.cancelPendingRequestsBetween(alice, bob));
        assertTrue(friendDao.insertUserBlock(alice, bob));
        assertTrue(friendDao.findPendingRequestsByReceiverId(alice, null).isEmpty(),
                "blocking must clear the blocked sender's pending request from the list");
        assertFalse(friendDao.acceptFriendRequest(requestId, alice),
                "a cancelled (rejected) request can no longer be accepted");

        // Legacy row: a pending request that somehow exists while blocked
        // must be hidden from the list and must not be acceptable.
        try (Connection connection = DatabaseConnection.getConnection()) {
            execute(connection,
                    "UPDATE friend_requests SET status = 'PENDING', responded_at = NULL "
                            + "WHERE sender_id = ? AND receiver_id = ?", bob, alice);
        }
        assertTrue(friendDao.findPendingRequestsByReceiverId(alice, null).isEmpty(),
                "pending requests from a blocked sender stay hidden");
        assertFalse(friendDao.acceptFriendRequest(requestId, alice),
                "accept must be refused while a block exists in either direction");
        assertFalse(friendDao.findFriendsByUserId(
                        alice, Instant.now().minus(Duration.ofMinutes(3)), null).stream()
                .anyMatch(f -> f.userId() == bob));

        assertTrue(friendDao.deleteUserBlock(alice, bob));
        assertTrue(friendDao.acceptFriendRequest(requestId, alice),
                "after unblocking, the still-pending request can be accepted again");
    }

    @Test
    void concurrentDirectConversationCreatesOnlyOneAndNonMemberCannotPost() throws Exception {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int outsider = createUser("Outsider");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var first = executor.submit(() -> {
                start.await();
                return chatDao.createOrOpenDirectConversation(alice, bob);
            });
            var second = executor.submit(() -> {
                start.await();
                return chatDao.createOrOpenDirectConversation(bob, alice);
            });
            start.countDown();

            int firstId = first.get(30, TimeUnit.SECONDS);
            int secondId = second.get(30, TimeUnit.SECONDS);

            assertTrue(firstId > 0 && secondId > 0,
                    "cả hai request đồng thời đều phải nhận được hội thoại, không lỗi");
            assertEquals(firstId, secondId, "hai request đồng thời phải dùng chung một hội thoại");
            createdConversationIds.add(firstId);
            assertEquals(1, countDirectConversations(alice, bob),
                    "DB chỉ được chứa một hội thoại trực tiếp cho cặp người dùng");
        } finally {
            executor.shutdownNow();
        }

        assertFalse(chatDao.insertMessage(createdConversationIds.get(0), outsider, "tin từ người ngoài"),
                "người không thuộc hội thoại không được gửi tin");
        assertTrue(chatDao.findMessagesByConversationId(createdConversationIds.get(0), outsider).isEmpty(),
                "người không thuộc hội thoại không đọc được tin nhắn");
        assertTrue(chatDao.insertMessage(createdConversationIds.get(0), alice, "tin hợp lệ từ thành viên"));
    }

    private int countDirectConversations(int a, int b) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM conversations WHERE conversation_type = 'DIRECT' "
                             + "AND direct_user_low_id = ? AND direct_user_high_id = ?")) {
            statement.setInt(1, Math.min(a, b));
            statement.setInt(2, Math.max(a, b));
            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    // ---------------------------------------------------------------- helpers

    private int createUser(String fullName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + (counter++);
        String username = "itf_" + suffix;
        String email = "itf_" + suffix + "@example.com";
        userDao.insertUser(new User(0, username, fullName, email, "",
                        LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER),
                "$2a$04$integrationtesthash000000000000000000000000000000");
        int userId = userDao.findByUsername(username).orElseThrow().userId();
        createdUserIds.add(userId);
        return userId;
    }

    private void insertFriendship(int a, int b) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT IGNORE INTO friendships (user_low_id, user_high_id) VALUES (?, ?)")) {
            statement.setInt(1, Math.min(a, b));
            statement.setInt(2, Math.max(a, b));
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private void softDelete(int userId) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE user_id = ?")) {
            statement.setInt(1, userId);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static void execute(Connection connection, String sql, int... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setInt(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
