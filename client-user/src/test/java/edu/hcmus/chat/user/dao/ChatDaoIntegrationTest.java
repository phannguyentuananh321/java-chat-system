package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.service.AuthServiceImplement;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.ChatServiceImplement;
import edu.hcmus.chat.user.service.EmailSender;
import edu.hcmus.chat.user.session.SessionContext;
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
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ChatDao integration test against a real MariaDB: per-user history clearing,
 * selected-message deletion, scoped search, and unread counting.
 * Runs only when {@code CHAT_IT_DB=true}.
 */
class ChatDaoIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();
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
        SessionContext.signOut();
        if (createdUserIds.isEmpty() && createdConversationIds.isEmpty()) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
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
    void clearHistoryHidesMessagesOnlyForActor() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int conversationId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(conversationId);
        assertTrue(chatDao.insertMessage(conversationId, alice, "tin của Alice"));
        assertTrue(chatDao.insertMessage(conversationId, bob, "tin của Bob"));

        assertTrue(chatDao.clearHistory(conversationId, alice));

        assertTrue(chatDao.findMessagesByConversationId(conversationId, alice).isEmpty(),
                "sau xoá lịch sử, Alice không còn thấy tin cũ");
        assertEquals(2, chatDao.findMessagesByConversationId(conversationId, bob).size(),
                "Bob vẫn thấy toàn bộ lịch sử của mình");
    }

    @Test
    void deleteSelectedMessagesOnlyForActorAndNonMemberCannotPost() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int outsider = createUser("Outsider");
        int conversationId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(conversationId);
        assertTrue(chatDao.insertMessage(conversationId, alice, "một"));
        assertTrue(chatDao.insertMessage(conversationId, bob, "hai"));
        assertTrue(chatDao.insertMessage(conversationId, alice, "ba"));

        assertFalse(chatDao.insertMessage(conversationId, outsider, "tin của người ngoài hội thoại"),
                "người không thuộc hội thoại không gửi được tin");
        assertTrue(chatDao.findMessagesByConversationId(conversationId, outsider).isEmpty(),
                "người không thuộc hội thoại không đọc được tin");

        var allOfBobView = chatDao.findMessagesByConversationId(conversationId, bob);
        List<Long> aliceMessageIds = allOfBobView.stream()
                .filter(m -> m.senderId() == alice)
                .map(edu.hcmus.chat.user.ui.DummyUserData.DummyMessage::messageId)
                .toList();
        assertEquals(2, aliceMessageIds.size());

        assertTrue(chatDao.deleteSelectedMessages(conversationId, alice, aliceMessageIds));

        var aliceView = chatDao.findMessagesByConversationId(conversationId, alice);
        assertEquals(1, aliceView.size());
        assertEquals("hai", aliceView.get(0).content());
        assertEquals(3, chatDao.findMessagesByConversationId(conversationId, bob).size(),
                "xoá phía Alice không ảnh hưởng tầm nhìn của Bob");
    }

    @Test
    void searchMessagesScopesByConversationAndFindsAcrossConversations() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int carol = createUser("Carol");
        int directId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(directId);
        assertTrue(chatDao.createGroupConversation("Nhóm tìm kiếm", alice, List.of(bob, carol)));
        int groupId = chatDao.findConversationsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.isGroup() && c.name().equals("Nhóm tìm kiếm"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(groupId);

        assertTrue(chatDao.insertMessage(directId, bob, "hello needle in direct"));
        assertTrue(chatDao.insertMessage(groupId, carol, "another NEEDLE in group"));

        List<ChatService.MessageSearchHit> inDirect = chatDao.searchMessages(alice, "needle", directId);
        assertEquals(1, inDirect.size());
        assertEquals(directId, inDirect.get(0).conversationId());
        assertEquals(bob, inDirect.get(0).senderId());

        List<ChatService.MessageSearchHit> everywhere = chatDao.searchMessages(alice, "needle", null);
        assertEquals(2, everywhere.size(), "tìm xuyên hội thoại thấy cả hai tin, không phân biệt hoa thường");

        assertTrue(chatDao.insertMessage(directId, alice, "100% sure"));
        List<ChatService.MessageSearchHit> percentHits = chatDao.searchMessages(alice, "%", null);
        assertEquals(1, percentHits.size(), "ký tự % trong từ khoá phải được escape, không khớp mọi tin");
        assertEquals("100% sure", percentHits.get(0).content());
    }

    @Test
    void unreadCountTracksAndClearsWhenMessagesAreRead() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int conversationId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(conversationId);
        assertTrue(chatDao.insertMessage(conversationId, alice, "một"));
        assertTrue(chatDao.insertMessage(conversationId, alice, "hai"));

        int unreadForBob = chatDao.findConversationsByUserId(bob, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.conversationId() == conversationId)
                .findFirst().orElseThrow().unreadCount();
        assertEquals(2, unreadForBob);

        assertEquals(2, chatDao.findMessagesByConversationId(conversationId, bob).size());

        int unreadAfterRead = chatDao.findConversationsByUserId(bob, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.conversationId() == conversationId)
                .findFirst().orElseThrow().unreadCount();
        assertEquals(0, unreadAfterRead, "đã mở hội thoại thì số chưa đọc về 0");

        int unreadForAlice = chatDao.findConversationsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.conversationId() == conversationId)
                .findFirst().orElseThrow().unreadCount();
        assertEquals(0, unreadForAlice, "tin của chính mình không tính chưa đọc");
    }

    @Test
    void groupManagementEnforcesAdminRulesAndMembership() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int carol = createUser("Carol");
        int dave = createUser("Dave");
        assertTrue(chatDao.createGroupConversation("Nhóm quản lý", alice, List.of(bob, carol)));
        int groupId = chatDao.findConversationsByUserId(alice, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.isGroup() && c.name().equals("Nhóm quản lý"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(groupId);

        assertTrue(chatDao.renameGroup(groupId, bob, "Tên mới bởi thành viên"),
                "thành viên hiện tại đổi được tên nhóm");
        assertFalse(chatDao.renameGroup(groupId, dave, "Tên bị hack"),
                "người ngoài nhóm không đổi được tên");

        assertTrue(chatDao.addGroupMembers(groupId, bob, List.of(dave), java.util.Map.of()),
                "thành viên thêm được người mới vào nhóm");
        assertFalse(chatDao.setGroupMemberAdmin(groupId, bob, dave, true),
                "thành viên thường không gán được admin");
        assertTrue(chatDao.setGroupMemberAdmin(groupId, alice, dave, true),
                "admin gán được admin cho thành viên");

        assertTrue(chatDao.removeGroupMember(groupId, dave, bob, java.util.Map.of()),
                "admin (Dave vừa được gán) xoá được thành viên");
        assertFalse(chatDao.removeGroupMember(groupId, carol, dave, java.util.Map.of()),
                "thành viên thường không xoá được thành viên khác");
        assertFalse(chatDao.insertMessage(groupId, bob, "tin từ người đã bị xoá"),
                "thành viên đã bị xoá không gửi tin được nữa");

        var members = chatDao.findGroupMembers(groupId);
        assertEquals(3, members.size(),
                "số thành viên hiển thị phải là số thật trong DB (Alice, Carol, Dave), không hardcode");
        assertFalse(members.stream().anyMatch(m -> m.userId() == bob));
        assertTrue(members.stream().anyMatch(m -> m.userId() == dave && m.memberRole().equals("ADMIN")));
    }

    @Test
    void encryptedGroupHidesPlaintextInDatabaseAndRotatedOutMemberCannotReadNewMessages() throws Exception {
        EmailSender noOpSender = (email, temporaryPassword) -> { };
        AuthServiceImplement authService = new AuthServiceImplement(
                userDao, new SessionDaoImplement(), new PasswordResetRequestDaoImplement(),
                new JdbcTransactionManager(), noOpSender, java.time.Clock.systemUTC());
        int aliceId = registerWithKeys(authService, "Enc Alice");
        int bobId = registerWithKeys(authService, "Enc Bob");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);

        assertTrue(authService.login(usernameById(aliceId), "password123"));
        assertTrue(chatService.createGroup("Nhóm mã hoá", List.of(bobId), true));
        int groupId = chatDao.findConversationsByUserId(aliceId, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.isGroup() && c.name().equals("Nhóm mã hoá"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(groupId);
        assertTrue(chatDao.findEncryptionInfo(groupId).encrypted(),
                "nhóm mới phải được mã hoá khi mọi thành viên đều có public key");

        chatService.sendMessage(groupId, "hello encrypted world");
        var rawContentsAfterFirst = rawMessageContents(groupId);
        assertEquals(1, rawContentsAfterFirst.size());
        assertFalse(rawContentsAfterFirst.get(0).contains("hello encrypted world"),
                "DB không được chứa plaintext của tin nhắn nhóm đã mã hoá");

        assertTrue(authService.login(usernameById(bobId), "password123"));
        assertEquals("hello encrypted world", chatService.getConversations().stream()
                        .filter(c -> c.conversationId() == groupId)
                        .findFirst().orElseThrow().lastMessage(),
                "xem trước trong danh sách hội thoại phải đã giải mã, không hiện ciphertext");
        assertTrue(chatService.getMessages(groupId).stream()
                        .anyMatch(m -> "hello encrypted world".equals(m.content())),
                "Bob đăng nhập và giải mã được tin nhắn nhóm");

        SessionContext.signIn(aliceId, usernameById(aliceId), 555L);
        assertTrue(chatService.removeGroupMember(groupId, bobId),
                "Alice (admin) xoá Bob khỏi nhóm kèm xoay khoá");
        chatService.sendMessage(groupId, "after rotation secret");

        var rawContentsAfterRotation = rawMessageContents(groupId);
        assertTrue(rawContentsAfterRotation.stream().noneMatch(c -> c.contains("after rotation secret")));

        SessionContext.signIn(bobId, usernameById(bobId), 556L);
        var bobView = chatService.getMessages(groupId);
        assertTrue(bobView.stream().anyMatch(m -> "hello encrypted world".equals(m.content())),
                "Bob vẫn đọc được tin cũ trước khi bị xoá (khoá cũ đã có)");
        assertTrue(bobView.stream().anyMatch(m -> "[Tin nhắn đã mã hoá]".equals(m.content())),
                "tin mới sau xoay khoá phải không đọc được với Bob đã bị xoá");
        assertFalse(chatService.removeGroupMember(groupId, aliceId),
                "Bob không còn là admin/thành viên nên không xoá được ai nữa");
    }

    @Test
    void plainGroupChoiceCreatesPlaintextGroupEvenWithKeyedMembers() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "Plain Alice");
        int bobId = registerWithKeys(authService, "Plain Bob");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        assertTrue(chatService.createGroup("Nhóm thường chủ động", List.of(bobId), false));
        int groupId = createdGroupId(aliceId, "Nhóm thường chủ động");
        assertFalse(chatDao.findEncryptionInfo(groupId).encrypted(),
                "user chose plain: group must stay unencrypted even though members have keys");

        chatService.sendMessage(groupId, "plain stored text");
        assertTrue(rawMessageContents(groupId).stream().anyMatch(c -> c.contains("plain stored text")),
                "plain group stores plaintext in DB (server-readable, never advertised as E2EE)");
    }

    @Test
    void encryptedGroupChoiceWithKeylessMemberFailsAndCreatesNothing() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "Strict Alice");
        int carolId = createUser("Keyless Carol");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        assertFalse(chatService.createGroup("Nhóm E2EE thiếu khoá", List.of(carolId), true),
                "E2EE choice must fail outright when a member has no public key");
        assertTrue(chatDao.findConversationsByUserId(
                        aliceId, Instant.now().minus(Duration.ofMinutes(3))).stream()
                        .noneMatch(c -> c.name().equals("Nhóm E2EE thiếu khoá")),
                "failed E2EE creation must not leave a downgraded plain group behind");
    }

    @Test
    void plainGroupMembershipChangesWorkWithoutKeys() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "PlainAdd Alice");
        int carolId = createUser("Plain Carol");
        int daveId = createUser("Plain Dave");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        assertTrue(chatService.createGroup("Nhóm thường thành viên", List.of(carolId), false));
        int groupId = createdGroupId(aliceId, "Nhóm thường thành viên");

        assertTrue(chatService.addGroupMembers(groupId, List.of(daveId)));
        assertTrue(chatService.removeGroupMember(groupId, carolId));

        var memberIds = chatDao.findGroupMembers(groupId).stream()
                .map(m -> m.userId()).sorted().toList();
        assertEquals(List.of(aliceId, daveId).stream().sorted().toList(), memberIds);
        assertFalse(chatDao.findEncryptionInfo(groupId).encrypted());
    }

    @Test
    void encryptedGroupRejectsKeylessAddedMemberAndStaysEncrypted() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "EncAdd Alice");
        int bobId = registerWithKeys(authService, "EncAdd Bob");
        int carolId = createUser("Keyless Added Carol");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        assertTrue(chatService.createGroup("Nhóm E2EE thêm thành viên", List.of(bobId), true));
        int groupId = createdGroupId(aliceId, "Nhóm E2EE thêm thành viên");

        assertFalse(chatService.addGroupMembers(groupId, List.of(carolId)),
                "adding a keyless member to an E2EE group must fail, not downgrade");
        assertTrue(chatDao.findEncryptionInfo(groupId).encrypted());
        assertFalse(chatDao.findGroupMembers(groupId).stream().anyMatch(m -> m.userId() == carolId));
    }

    @Test
    void plainGroupLateMemberSeesHistoryFromBeforeJoining() {
        int alice = createUser("Hist Alice");
        int bob = createUser("Hist Bob");
        int carol = createUser("Hist Carol");
        assertTrue(chatDao.createGroupConversation("Nhóm thường lịch sử", alice, List.of(bob)));
        int groupId = createdGroupId(alice, "Nhóm thường lịch sử");

        assertTrue(chatDao.insertMessage(groupId, alice, "before carol joined"));
        assertTrue(chatDao.addGroupMembers(groupId, alice, List.of(carol), java.util.Map.of()));

        var carolMessages = chatDao.findMessagesByConversationId(groupId, carol);
        assertTrue(carolMessages.stream().anyMatch(m -> m.content().equals("before carol joined")),
                "plain group: a late member must see messages from before joining");
        assertTrue(chatDao.searchMessages(carol, "before carol", groupId).stream()
                        .anyMatch(h -> h.content().contains("before carol joined")),
                "plain group search must follow the same visibility rule");
    }

    @Test
    void encryptedGroupLateMemberStillCannotSeeBeforeJoining() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "Hist Enc Alice");
        int bobId = registerWithKeys(authService, "Hist Enc Bob");
        int carolId = registerWithKeys(authService, "Hist Enc Carol");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        assertTrue(chatService.createGroup("Nhóm E2EE lịch sử", List.of(bobId), true));
        int groupId = createdGroupId(aliceId, "Nhóm E2EE lịch sử");
        chatService.sendMessage(groupId, "before carol secret");

        assertTrue(chatService.addGroupMembers(groupId, List.of(carolId)));
        assertTrue(authService.login(usernameById(carolId), "password123"));
        var carolMessages = chatService.getMessages(groupId);
        assertTrue(carolMessages.stream().noneMatch(m -> m.content().equals("before carol secret")),
                "E2EE group: pre-join messages stay invisible to a late member (no old key)");

        SessionContext.signIn(aliceId, usernameById(aliceId), 778L);
        chatService.sendMessage(groupId, "after carol joined");
        assertTrue(authService.login(usernameById(carolId), "password123"));
        assertTrue(chatService.getMessages(groupId).stream()
                        .anyMatch(m -> m.content().equals("after carol joined")),
                "E2EE group: messages after joining are visible and decrypted");
    }

    private AuthServiceImplement newAuthService() {
        return new AuthServiceImplement(userDao, new SessionDaoImplement(),
                new PasswordResetRequestDaoImplement(), new JdbcTransactionManager(),
                (email, temporaryPassword) -> { }, java.time.Clock.systemUTC());
    }

    private int registerWithKeys(AuthServiceImplement authService, String fullName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + (counter++);
        String username = "itenc_" + suffix;
        String email = "itenc_" + suffix + "@example.com";
        assertTrue(authService.register(username, "password123", fullName, email, "",
                LocalDate.of(2000, 1, 1), GenderType.OTHER));
        int userId = userDao.findByUsername(username).orElseThrow().userId();
        createdUserIds.add(userId);
        return userId;
    }

    private String usernameById(int userId) {
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT username FROM users WHERE user_id = ?")) {
            statement.setInt(1, userId);
            try (var rs = statement.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private List<String> rawMessageContents(int conversationId) {
        List<String> contents = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT content FROM messages WHERE conversation_id = ? ORDER BY message_id")) {
            statement.setInt(1, conversationId);
            try (var rs = statement.executeQuery()) {
                while (rs.next()) {
                    contents.add(rs.getString(1));
                }
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
        return contents;
    }

    @Test
    void conversationOnlineStatusReflectsRecentLastSeen() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int conversationId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(conversationId);
        Instant now = Instant.now();
        long bobSessionId = sessionDao.createSession(bob, now.minus(Duration.ofMinutes(1)));

        var recentView = chatDao.findConversationsByUserId(
                alice, now.minus(Duration.ofMinutes(3)));
        assertTrue(recentView.stream()
                        .filter(c -> c.conversationId() == conversationId)
                        .findFirst().orElseThrow().isOnline(),
                "Bob có last_seen trong 3 phút gần nhất thì hội thoại hiện online");

        sessionDao.touch(bobSessionId, now.minus(Duration.ofMinutes(10)));
        var staleView = chatDao.findConversationsByUserId(
                alice, now.minus(Duration.ofMinutes(3)));
        assertFalse(staleView.stream()
                        .filter(c -> c.conversationId() == conversationId)
                        .findFirst().orElseThrow().isOnline(),
                "last_seen 10 phút trước thì offline dù session chưa logout");
    }

    @Test
    void lastAdminCannotDemoteSelfUntilAdminIsTransferred() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        assertTrue(chatDao.createGroupConversation("Nhóm chuyển quyền", alice, List.of(bob)));
        int groupId = createdGroupId(alice, "Nhóm chuyển quyền");

        assertFalse(chatDao.setGroupMemberAdmin(groupId, alice, alice, false),
                "admin duy nhất không tự hạ quyền được");
        assertFalse(chatDao.removeGroupMember(groupId, alice, alice, java.util.Map.of()),
                "admin duy nhất không tự xoá/rời khỏi nhóm được (DAO chặn tự xoá, chưa có luồng leave nào khác)");
        assertFalse(chatDao.removeGroupMember(groupId, bob, alice, java.util.Map.of()),
                "thành viên thường không xoá được admin duy nhất");
        assertTrue(chatDao.setGroupMemberAdmin(groupId, alice, bob, true));
        assertTrue(chatDao.setGroupMemberAdmin(groupId, alice, alice, false),
                "sau khi đã chuyển quyền cho Bob thì Alice hạ quyền được");

        assertFalse(chatDao.setGroupMemberAdmin(groupId, bob, bob, false),
                "Bob giờ là admin duy nhất nên không tự hạ quyền được nữa");
        assertFalse(chatDao.removeGroupMember(groupId, alice, bob, java.util.Map.of()),
                "Alice không còn admin nên không xoá được Bob");
        var members = chatDao.findGroupMembers(groupId);
        assertEquals(1, members.stream().filter(m -> m.memberRole().equals("ADMIN")).count());
        assertEquals(bob, members.stream()
                .filter(m -> m.memberRole().equals("ADMIN")).findFirst().orElseThrow().userId());
    }

    @Test
    void conversationPreviewSkipsDeletedLastMessage() {
        int alice = createUser("Preview Alice");
        int bob = createUser("Preview Bob");
        int conversationId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(conversationId);
        assertTrue(chatDao.insertMessage(conversationId, alice, "first message"));
        assertTrue(chatDao.insertMessage(conversationId, alice, "secret last message"));
        long lastId = chatDao.findMessagesByConversationId(conversationId, alice).stream()
                .mapToLong(m -> m.messageId()).max().orElseThrow();
        assertTrue(chatDao.deleteSelectedMessages(conversationId, alice, List.of(lastId)));

        var contact = chatDao.findConversationsByUserId(
                        alice, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.conversationId() == conversationId).findFirst().orElseThrow();
        assertEquals("first message", contact.lastMessage(),
                "preview must fall back to the newest not-deleted message");
    }

    @Test
    void encryptedSearchFindsPlaintextAndPlainInsertIntoEncryptedGroupIsRejected() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "Search Alice");
        int bobId = registerWithKeys(authService, "Search Bob");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));
        assertTrue(chatService.createGroup("Nhóm E2EE tìm kiếm", List.of(bobId), true));
        int groupId = createdGroupId(aliceId, "Nhóm E2EE tìm kiếm");
        chatService.sendMessage(groupId, "a findable secretword here");

        assertFalse(chatDao.insertMessage(groupId, aliceId, "plaintext into encrypted group"),
                "plain insert into an E2EE conversation must be rejected at DAO level");
        assertFalse(chatDao.insertEncryptedMessage(groupId, aliceId, "AAAA", 99, "AAAA"),
                "encrypted insert with a stale key version must be rejected");

        assertTrue(chatService.searchMessages("secretword", groupId).stream()
                        .anyMatch(h -> h.content().contains("secretword")),
                "scoped search inside an E2EE group must match decrypted content");
        assertTrue(chatService.searchMessages("secretword", null).stream()
                        .anyMatch(h -> h.conversationId() == groupId && h.content().contains("secretword")),
                "global search must also find E2EE group messages");
    }

    @Test
    void readdedMemberStartsAsPlainMemberAndDuplicateAddKeepsHistory() {
        AuthServiceImplement authService = newAuthService();
        int aliceId = registerWithKeys(authService, "Readd Alice");
        int bobId = registerWithKeys(authService, "Readd Bob");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        assertTrue(chatService.createGroup("Nhóm E2EE thêm lại", List.of(bobId), true));
        int groupId = createdGroupId(aliceId, "Nhóm E2EE thêm lại");
        chatService.sendMessage(groupId, "before duplicate add");

        // Duplicate add of an already-active member must keep joined_at/history.
        assertTrue(chatService.addGroupMembers(groupId, List.of(bobId)));
        assertTrue(authService.login(usernameById(bobId), "password123"));
        assertTrue(chatService.getMessages(groupId).stream()
                        .anyMatch(m -> m.content().equals("before duplicate add")),
                "duplicate add must not hide previously visible E2EE history");

        // Former admin removed then re-added must come back as MEMBER.
        SessionContext.signIn(aliceId, usernameById(aliceId), 881L);
        assertTrue(chatDao.setGroupMemberAdmin(groupId, aliceId, bobId, true));
        assertTrue(chatService.removeGroupMember(groupId, bobId));
        assertTrue(chatService.addGroupMembers(groupId, List.of(bobId)));
        var bobRole = chatDao.findGroupMembers(groupId).stream()
                .filter(m -> m.userId() == bobId).findFirst().orElseThrow().memberRole();
        assertEquals("MEMBER", bobRole, "re-added former admin must not regain ADMIN");
    }

    @Test
    void directConversationRejectsAddedMembersAndGroupMembersStayPrivate() {
        int alice = createUser("DirectGuard Alice");
        int bob = createUser("DirectGuard Bob");
        int carol = createUser("DirectGuard Carol");
        int directId = chatDao.createOrOpenDirectConversation(alice, bob);
        createdConversationIds.add(directId);

        assertFalse(chatDao.addGroupMembers(directId, alice, List.of(carol), java.util.Map.of()),
                "a third user must not be addable to a direct conversation");

        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        SessionContext.signIn(carol, usernameById(carol), 882L);
        assertTrue(chatService.getGroupMembers(directId).isEmpty(),
                "non-members must not enumerate a conversation's members");
    }

    @Test
    void concurrentDemotionOfTwoAdminsLeavesExactlyOneAdmin() throws Exception {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        assertTrue(chatDao.createGroupConversation("Nhóm đua quyền", alice, List.of(bob)));
        int groupId = createdGroupId(alice, "Nhóm đua quyền");
        assertTrue(chatDao.setGroupMemberAdmin(groupId, alice, bob, true));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            var aliceDemotes = executor.submit(() -> {
                start.await();
                return chatDao.setGroupMemberAdmin(groupId, alice, alice, false);
            });
            var bobDemotes = executor.submit(() -> {
                start.await();
                return chatDao.setGroupMemberAdmin(groupId, bob, bob, false);
            });
            start.countDown();

            boolean aliceResult = aliceDemotes.get(30, TimeUnit.SECONDS);
            boolean bobResult = bobDemotes.get(30, TimeUnit.SECONDS);

            assertTrue(aliceResult ^ bobResult,
                    "hai admin đồng thời tự hạ quyền: chỉ một người hạ được, người còn lại bị chặn");
        } finally {
            executor.shutdownNow();
        }

        var members = chatDao.findGroupMembers(groupId);
        assertEquals(1, members.stream().filter(m -> m.memberRole().equals("ADMIN")).count(),
                "nhóm không bao giờ mất hết admin khi hai admin đua nhau hạ quyền");
    }

    @Test
    void assignAdminRequiresActiveMembership() {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        int outsider = createUser("Outsider");
        assertTrue(chatDao.createGroupConversation("Nhóm kiểm quyền", alice, List.of(bob)));
        int groupId = createdGroupId(alice, "Nhóm kiểm quyền");

        assertFalse(chatDao.setGroupMemberAdmin(groupId, alice, outsider, true),
                "không gán admin được cho người chưa tham gia nhóm");

        assertTrue(chatDao.removeGroupMember(groupId, alice, bob, java.util.Map.of()));
        assertFalse(chatDao.setGroupMemberAdmin(groupId, alice, bob, true),
                "không gán admin được cho thành viên đã bị xoá khỏi nhóm");
    }

    @Test
    void groupWithoutAnyAdminStaysBrickedUntilGuardedRecovery() throws Exception {
        int alice = createUser("Alice");
        int bob = createUser("Bob");
        assertTrue(chatDao.createGroupConversation("Nhóm mồ côi", alice, List.of(bob)));
        int groupId = createdGroupId(alice, "Nhóm mồ côi");

        // Simulate pre-fix legacy data: the last admin demoted themselves, leaving zero admins.
        try (Connection connection = DatabaseConnection.getConnection()) {
            execute(connection,
                    "UPDATE conversation_members SET member_role = 'MEMBER' "
                            + "WHERE conversation_id = ? AND member_role = 'ADMIN'",
                    groupId);
        }
        assertEquals(0, chatDao.findGroupMembers(groupId).stream()
                .filter(m -> m.memberRole().equals("ADMIN")).count());

        // No normal app path may resurrect admin rights: only a group admin can assign
        // admin, and nobody qualifies any more, so the group stays bricked until an
        // out-of-band DBA recovery (below) runs. Self-promotion must NOT be allowed.
        assertFalse(chatDao.setGroupMemberAdmin(groupId, alice, alice, true),
                "nhóm đã mất hết admin: thành viên không tự phong admin qua luồng thường được");
        assertFalse(chatDao.setGroupMemberAdmin(groupId, alice, bob, true));
        assertFalse(chatDao.removeGroupMember(groupId, alice, bob, java.util.Map.of()),
                "nhóm đã mất hết admin: không xoá được thành viên vì không còn ai có quyền");

        // Proposed recovery procedure (manual DBA step, NOT app code): inside one
        // transaction, lock the conversation row, promote the earliest-joined active
        // member, guarded by NOT EXISTS so re-running it can never create a second
        // admin or override a healthy group.
        int recovered;
        try (Connection connection = DatabaseConnection.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT 1 FROM conversations WHERE conversation_id = ? FOR UPDATE")) {
                    lock.setInt(1, groupId);
                    assertTrue(lock.executeQuery().next());
                }
                try (PreparedStatement stmt = connection.prepareStatement(
                        "UPDATE conversation_members cm SET cm.member_role = 'ADMIN' "
                                + "WHERE cm.conversation_id = ? AND cm.left_at IS NULL "
                                + "AND NOT EXISTS (SELECT 1 FROM conversation_members a "
                                + "WHERE a.conversation_id = ? AND a.member_role = 'ADMIN' AND a.left_at IS NULL) "
                                + "ORDER BY cm.joined_at ASC, cm.user_id ASC LIMIT 1")) {
                    stmt.setInt(1, groupId);
                    stmt.setInt(2, groupId);
                    recovered = stmt.executeUpdate();
                }
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
        assertEquals(1, recovered, "khôi phục chỉ phong đúng một admin");
        var members = chatDao.findGroupMembers(groupId);
        assertEquals(1, members.stream().filter(m -> m.memberRole().equals("ADMIN")).count());
        assertEquals(alice, members.stream()
                        .filter(m -> m.memberRole().equals("ADMIN")).findFirst().orElseThrow().userId(),
                "người tham gia sớm nhất (người tạo nhóm) được khôi phục làm admin");

        // Normal flows resume after recovery: the restored admin can transfer rights.
        assertTrue(chatDao.setGroupMemberAdmin(groupId, alice, bob, true));
        assertTrue(chatDao.setGroupMemberAdmin(groupId, alice, alice, false));
    }

    private int createdGroupId(int creatorId, String groupName) {
        int groupId = chatDao.findConversationsByUserId(
                        creatorId, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.isGroup() && c.name().equals(groupName))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(groupId);
        return groupId;
    }

    // ---------------------------------------------------------------- helpers

    private int createUser(String fullName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + (counter++);
        String username = "itchat_" + suffix;
        String email = "itchat_" + suffix + "@example.com";
        userDao.insertUser(new User(0, username, fullName, email, "",
                        LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER),
                "$2a$04$integrationtesthash000000000000000000000000000000");
        int userId = userDao.findByUsername(username).orElseThrow().userId();
        createdUserIds.add(userId);
        return userId;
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
