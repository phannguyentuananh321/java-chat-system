package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.dao.DatabaseConnection;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.socket.ChatSocketServer;
import edu.hcmus.chat.user.session.SessionContext;
import org.junit.jupiter.api.AfterEach;
import org.mindrot.jbcrypt.BCrypt;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real-TCP-socket realtime integration test: two {@link SocketChatService} clients
 * connect to a {@link ChatSocketServer} running in the test JVM
 * (ephemeral port), sharing MariaDB through the existing DAOs. Verifies
 * the online recipient gets the event instantly and the offline recipient sees it on
 * reconnecting. Runs only when {@code CHAT_IT_DB=true}.
 */
class ChatSocketMySqlIntegrationTest {

    private final UserDao userDao = new UserDaoImplement();

    private static final String TEST_PASSWORD = "password123";

    private final Map<Integer, String> usernamesById = new HashMap<>();
    private final List<Integer> createdUserIds = new ArrayList<>();
    private final List<Integer> createdConversationIds = new ArrayList<>();
    private final List<SocketChatService> clients = new ArrayList<>();
    private ChatSocketServer server;
    private int counter;

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeTrue("true".equalsIgnoreCase(System.getenv("CHAT_IT_DB")),
                "Bỏ qua integration test: đặt CHAT_IT_DB=true để chạy");
        SessionContext.signOut();
        server = new ChatSocketServer(new ChatDaoImplement());
        server.start();
    }

    @AfterEach
    void tearDown() {
        clients.forEach(SocketChatService::close);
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
    void realtimeMessageReachesOnlineRecipientAndOfflineRecipientOnReconnect() throws Exception {
        int aliceId = createUser("Alice Socket");
        int bobId = createUser("Bob Socket");

        SocketChatService aliceClient = newClient();
        SocketChatService bobClient = newClient();

        clientAsAlice(aliceClient, aliceId);
        int conversationId = aliceClient.createOrOpenDirectConversation(bobId);
        assertTrue(conversationId > 0);
        createdConversationIds.add(conversationId);

        clientAsBob(bobClient, bobId);
        assertEquals(conversationId, bobClient.createOrOpenDirectConversation(aliceId));

        CountDownLatch realtimeReceived = new CountDownLatch(1);
        AtomicInteger receivedConversationId = new AtomicInteger(-1);
        bobClient.setOnMessageReceived(id -> {
            receivedConversationId.set(id);
            realtimeReceived.countDown();
        });

        // Establish Bob's connection + event channel before Alice sends.
        assertTrue(bobClient.getConversations().stream()
                .anyMatch(c -> c.conversationId() == conversationId));

        SessionContext.signIn(aliceId, "alice_socket", 101L);
        aliceClient.sendMessage(conversationId, "hello realtime");

        assertTrue(realtimeReceived.await(10, TimeUnit.SECONDS),
                "Bob (đang online) phải nhận event chat.message qua socket");
        assertEquals(conversationId, receivedConversationId.get());

        SessionContext.signIn(bobId, "bob_socket", 102L);
        assertTrue(bobClient.getMessages(conversationId).stream()
                .anyMatch(m -> "hello realtime".equals(m.content())),
                "Bob đọc được tin vừa nhận qua đường socket");

        // Bob disconnects (offline); Alice sends more; Bob reconnecting with a new client must see it.
        bobClient.close();
        SessionContext.signIn(aliceId, usernamesById.get(aliceId), 103L);
        aliceClient.sendMessage(conversationId, "hello offline");

        SocketChatService bobReconnect = newClient();
        SessionContext.signIn(bobId, usernamesById.get(bobId), 104L);
        bobReconnect.setConnectionPassword(TEST_PASSWORD.toCharArray());
        assertTrue(bobReconnect.getMessages(conversationId).stream()
                .anyMatch(m -> "hello offline".equals(m.content())),
                "tin gửi lúc offline phải được giao khi Bob kết nối lại");
    }

    @Test
    void socketCreateGroupHonoursExplicitEncryptionMode() {
        int aliceId = createUser("Alice Socket Group");
        int bobId = createUser("Bob Socket Group");

        SocketChatService aliceClient = newClient();
        clientAsAlice(aliceClient, aliceId);

        assertTrue(aliceClient.createGroup("Socket plain group", List.of(bobId), false));
        ChatDaoImplement dao = new ChatDaoImplement();
        int plainGroupId = dao.findConversationsByUserId(
                        aliceId, java.time.Instant.now().minus(java.time.Duration.ofMinutes(3))).stream()
                .filter(c -> c.name().equals("Socket plain group"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(plainGroupId);
        assertFalse(dao.findEncryptionInfo(plainGroupId).encrypted(),
                "plain choice over socket must persist is_encrypted=false");

        assertFalse(aliceClient.createGroup("Socket encrypted group", List.of(bobId), true),
                "both users are keyless: E2EE choice must fail instead of downgrading to plain");
        assertTrue(dao.findConversationsByUserId(
                        aliceId, java.time.Instant.now().minus(java.time.Duration.ofMinutes(3))).stream()
                        .noneMatch(c -> c.name().equals("Socket encrypted group")),
                "failed E2EE creation over socket must leave no group behind");
    }

    @Test
    void dataChangedEventsReachPeersForFriendRelayAndGroupChanges() throws Exception {
        int aliceId = createUser("Alice Events");
        int bobId = createUser("Bob Events");
        int carolId = createUser("Carol Events");

        SocketChatService aliceClient = newClient();
        SocketChatService bobClient = newClient();
        clientAsBob(bobClient, bobId);

        // Establish Bob's bound socket session so the server can push to him.
        bobClient.getConversations(); // establishes the bound socket session
        List<SocketChatService.DataChanged> bobEvents = new CopyOnWriteArrayList<>();
        bobClient.addDataChangedListener(bobEvents::add);

        // Friend relay: Alice's client relays a friends-changed ping through the server.
        clientAsAlice(aliceClient, aliceId);
        aliceClient.notifyDataChanged("friend", 0, List.of(bobId));
        awaitCondition(() -> bobEvents.stream().anyMatch(e -> e.scope().equals("friend")),
                "Bob phải nhận event làm mới bạn bè qua relay của Alice");

        // Group broadcast: adding Carol must push a group event to existing members (Bob).
        assertTrue(aliceClient.createGroup("Socket realtime group", List.of(bobId), false));
        int groupId = new ChatDaoImplement().findConversationsByUserId(
                        aliceId, java.time.Instant.now().minus(java.time.Duration.ofMinutes(3))).stream()
                .filter(c -> c.name().equals("Socket realtime group"))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(groupId);
        bobEvents.clear();

        SessionContext.signIn(aliceId, usernamesById.get(aliceId), 203L);
        assertTrue(aliceClient.addGroupMembers(groupId, List.of(carolId)));
        awaitCondition(() -> bobEvents.stream()
                        .anyMatch(e -> e.scope().equals("group") && e.conversationId() == groupId),
                "Bob (thành viên hiện có) phải nhận event thay đổi nhóm khi Carol được thêm vào");
    }

    private static void awaitCondition(java.util.function.BooleanSupplier condition, String message)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        assertTrue(condition.getAsBoolean(), message);
    }

    // ---------------------------------------------------------------- helpers

    private SocketChatService newClient() {
        SocketChatService service = new SocketChatService(
                "127.0.0.1", server.port(), new ChatServiceImplement());
        clients.add(service);
        return service;
    }

    private void clientAsAlice(SocketChatService service, int userId) {
        SessionContext.signIn(userId, usernamesById.get(userId), 201L);
        service.setConnectionPassword(TEST_PASSWORD.toCharArray());
    }

    private void clientAsBob(SocketChatService service, int userId) {
        SessionContext.signIn(userId, usernamesById.get(userId), 202L);
        service.setConnectionPassword(TEST_PASSWORD.toCharArray());
    }

    private int createUser(String fullName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + (counter++);
        String username = "itsock_" + suffix;
        String email = "itsock_" + suffix + "@example.com";
        userDao.insertUser(new User(0, username, fullName, email, "",
                        LocalDate.of(2000, 1, 1), GenderType.OTHER, AccountStatus.ACTIVE, UserRole.USER),
                BCrypt.hashpw(TEST_PASSWORD, BCrypt.gensalt(4)));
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
