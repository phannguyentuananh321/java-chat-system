package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.service.ChatService;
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
