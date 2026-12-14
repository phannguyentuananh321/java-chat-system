package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.common.protocol.ApException;
import edu.hcmus.chat.common.protocol.client.ApClient;
import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.dao.DatabaseConnection;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.socket.ChatSocketServer;
import edu.hcmus.chat.user.session.SessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mindrot.jbcrypt.BCrypt;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies server-side socket-chat authentication: /chat/login must
 * BCrypt-check against the DB, identity binds from the verified record, and every
 * later request must not let the client claim another user's id.
 * Runs only when {@code CHAT_IT_DB=true}.
 */
class ChatSocketSecurityIntegrationTest {

    private static final String ALICE_PASSWORD = "alicePassword123";
    private static final String BOB_PASSWORD = "bobPassword456";

    private final UserDao userDao = new UserDaoImplement();
    private final ChatDao chatDao = new ChatDaoImplement();

    private final Map<Integer, String> usernamesById = new HashMap<>();
    private final List<Integer> createdUserIds = new ArrayList<>();
    private final List<Integer> createdConversationIds = new ArrayList<>();
    private final List<ApClient> clients = new ArrayList<>();
    private ChatSocketServer server;
    private int aliceId;
    private int bobId;
    private int counter;

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("CHAT_IT_DB")),
                "Bỏ qua integration test: đặt CHAT_IT_DB=true để chạy");
        SessionContext.signOut();
        aliceId = createUser("Alice");
        bobId = createUser("Bob");
        server = new ChatSocketServer(new ChatDaoImplement(), new UserDaoImplement(), 0);
        server.start();
    }

    @AfterEach
    void tearDown() {
        clients.forEach(client -> {
            try {
                client.close();
            } catch (Exception ignored) {
                // closing test clients; errors ignored
            }
        });
        clients.clear();
        if (server != null) {
            server.close();
        }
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
    void wrongPasswordIsRejected() throws Exception {
        try (ApClient client = connect()) {
            ApException error = assertThrows(ApException.class, () -> login(client, aliceId, "wrong-password"));
            assertEquals(401, error.statusCode());
        }
    }

    @Test
    void claimedUserIdOfAnotherUserIsRejected() throws Exception {
        try (ApClient client = connect()) {
            // Bob's correct password but Alice's claimed userId: the server must reject
            // because the verified userId (Bob) differs from the claimed one (Alice).
            ApException error = assertThrows(ApException.class,
                    () -> loginRaw(client, aliceId, usernamesById.get(bobId), BOB_PASSWORD));
            assertEquals(401, error.statusCode());
        }
    }

    @Test
    void unauthenticatedAndSpoofedSenderAreRejectedButBoundUserCanSend() throws Exception {
        int conversationId = chatDao.createOrOpenDirectConversation(aliceId, bobId);
        createdConversationIds.add(conversationId);

        try (ApClient anonymous = connect()) {
            ApException error = assertThrows(ApException.class,
                    () -> anonymous.send("/chat/send",
                            Map.of("conversationId", conversationId, "senderId", aliceId, "content", "hi"),
                            Boolean.class),
                    "chưa đăng nhập qua socket thì không gửi được tin");
            assertEquals(401, error.statusCode());
        }

        try (ApClient aliceClient = connect()) {
            login(aliceClient, aliceId, ALICE_PASSWORD);

            ApException spoof = assertThrows(ApException.class,
                    () -> aliceClient.send("/chat/send",
                            Map.of("conversationId", conversationId, "senderId", bobId, "content", "giả mạo Bob"),
                            Boolean.class),
                    "đã bind là Alice thì không giả mạo được Bob");
            assertEquals(401, spoof.statusCode());

            Boolean sent = aliceClient.send("/chat/send",
                    Map.of("conversationId", conversationId, "senderId", aliceId, "content", "tin hợp lệ"),
                    Boolean.class);
            assertTrue(Boolean.TRUE.equals(sent));
        }

        assertTrue(chatDao.findMessagesByConversationId(conversationId, bobId).stream()
                .anyMatch(m -> "tin hợp lệ".equals(m.content())),
                "chỉ tin gửi với danh tính đã bind mới được lưu");
    }

    // ---------------------------------------------------------------- helpers

    private ApClient connect() throws Exception {
        ApClient client = ApClient.connect("127.0.0.1", server.port());
        clients.add(client);
        return client;
    }

    private void login(ApClient client, int userId, String password) throws Exception {
        loginRaw(client, userId, usernamesById.get(userId), password);
    }

    private static void loginRaw(ApClient client, int userId, String username, String password) throws Exception {
        client.send("/chat/login",
                Map.of("userId", userId, "username", username, "password", password), Void.class);
    }

    private int createUser(String fullName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + (counter++);
        String username = "itsocksec_" + suffix;
        String email = "itsocksec_" + suffix + "@example.com";
        String rawPassword = fullName.equals("Alice") ? ALICE_PASSWORD : BOB_PASSWORD;
        userDao.insertUser(new User(0, username, fullName, email, "",
                        LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER),
                BCrypt.hashpw(rawPassword, BCrypt.gensalt(4)));
        int userId = userDao.findByUsername(username).orElseThrow().userId();
        usernamesById.put(userId, username);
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
