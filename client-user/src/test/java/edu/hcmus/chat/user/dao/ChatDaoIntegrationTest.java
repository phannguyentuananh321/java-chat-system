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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test ChatDao với MariaDB thật: xoá lịch sử cho từng người,
 * xoá tin nhắn chọn lọc, tìm kiếm theo phạm vi và bộ đếm chưa đọc.
 * Chỉ chạy khi {@code CHAT_IT_DB=true}.
 */
class ChatDaoIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();
    private final ChatDao chatDao = new ChatDaoImplement();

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
        int groupId = chatDao.findConversationsByUserId(alice).stream()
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

        int unreadForBob = chatDao.findConversationsByUserId(bob).stream()
                .filter(c -> c.conversationId() == conversationId)
                .findFirst().orElseThrow().unreadCount();
        assertEquals(2, unreadForBob);

        assertEquals(2, chatDao.findMessagesByConversationId(conversationId, bob).size());

        int unreadAfterRead = chatDao.findConversationsByUserId(bob).stream()
                .filter(c -> c.conversationId() == conversationId)
                .findFirst().orElseThrow().unreadCount();
        assertEquals(0, unreadAfterRead, "đã mở hội thoại thì số chưa đọc về 0");

        int unreadForAlice = chatDao.findConversationsByUserId(alice).stream()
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
        int groupId = chatDao.findConversationsByUserId(alice).stream()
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
        assertTrue(chatService.createGroup("Nhóm mã hoá", List.of(bobId)));
        int groupId = chatDao.findConversationsByUserId(aliceId).stream()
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
