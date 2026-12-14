package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.dao.DatabaseConnection;
import edu.hcmus.chat.user.dao.JdbcTransactionManager;
import edu.hcmus.chat.user.dao.PasswordResetRequestDaoImplement;
import edu.hcmus.chat.user.dao.SessionDaoImplement;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.service.AuthServiceImplement;
import edu.hcmus.chat.user.service.ChatServiceImplement;
import edu.hcmus.chat.user.service.LlmService;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.ui.components.ChatBubblePanel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UI-state proof for the E2EE blind spot: an encrypted group with ZERO
 * messages (nothing to read an {@code encrypted} flag from) must still have
 * both AI buttons locked, decided from conversation metadata. The injected
 * fake mirrors the real {@code GroqLlmService} contract
 * ({@code isUsableForConversation} from {@code is_encrypted} metadata and
 * never calling the API); the real fail-closed implementation is covered by
 * {@code GroqLlmServiceTest}. Runs only when {@code CHAT_IT_DB=true}.
 */
class ChatMainPanelLlmIntegrationTest {

    private static final class MetadataFakeLlm implements LlmService {
        private final ChatDao chatDao = new ChatDaoImplement();

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public boolean isUsableForConversation(int conversationId) {
            return !chatDao.findEncryptionInfo(conversationId).encrypted();
        }

        @Override
        public List<String> suggestReplies(int conversationId, String conversationName,
                                           List<ChatSnippet> recentMessages) {
            throw new AssertionError("AI must not be called in this UI-state test");
        }

        @Override
        public String rewriteDraft(int conversationId, String draft) {
            throw new AssertionError("AI must not be called in this UI-state test");
        }
    }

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
        if (createdUserIds.isEmpty() && createdConversationIds.isEmpty()) {
            return;
        }
        try (Connection connection = DatabaseConnection.getConnection()) {
            for (int conversationId : createdConversationIds) {
                execute(connection, "DELETE FROM conversations WHERE conversation_id = ?", conversationId);
            }
            for (int userId : createdUserIds) {
                execute(connection, "DELETE FROM users WHERE user_id = ?", userId);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aiButtonsLockedForEmptyEncryptedGroupButOpenForVerifiedPlainConversations() throws Exception {
        AuthServiceImplement authService = new AuthServiceImplement(
                userDao, new SessionDaoImplement(), new PasswordResetRequestDaoImplement(),
                new JdbcTransactionManager(), (email, temporaryPassword) -> { }, Clock.systemUTC());
        int aliceId = registerWithKeys(authService, "LLM Alice");
        int bobId = registerWithKeys(authService, "LLM Bob");
        ChatServiceImplement chatService = new ChatServiceImplement(chatDao);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);

        assertTrue(authService.login(usernameById(aliceId), "password123"));

        String encryptedName = "Nhóm E2EE trống " + suffix;
        assertTrue(chatService.createGroup(encryptedName, List.of(bobId), true));
        int encryptedGroupId = findConversationId(aliceId, encryptedName);
        assertTrue(chatDao.findEncryptionInfo(encryptedGroupId).encrypted(),
                "group must be encrypted (all members have public keys)");
        assertTrue(chatService.getMessages(encryptedGroupId).isEmpty(),
                "the blind spot: an E2EE group with zero messages to derive flags from");

        String plainName = "Nhóm thường trống " + suffix;
        assertTrue(chatDao.createGroupConversation(plainName, aliceId, List.of(bobId)));
        int plainGroupId = findConversationId(aliceId, plainName);
        assertFalse(chatDao.findEncryptionInfo(plainGroupId).encrypted());

        int directId = chatDao.createOrOpenDirectConversation(aliceId, bobId);
        createdConversationIds.add(directId);

        AtomicReference<ChatMainPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(new ChatMainPanel(new MetadataFakeLlm())));
        ChatMainPanel panel = panelRef.get();

        selectConversation(panel, encryptedGroupId);
        assertFalse(findButton(panel, "Gợi ý AI").isEnabled(),
                "empty E2EE group must lock the suggest button from metadata alone");
        assertFalse(findButton(panel, "Sửa bằng AI").isEnabled(),
                "empty E2EE group must lock the rewrite button from metadata alone");

        selectConversation(panel, plainGroupId);
        assertFalse(findButton(panel, "Gợi ý AI").isEnabled(),
                "verified plain group with zero messages has nothing to suggest from yet");

        assertTrue(chatDao.insertMessage(plainGroupId, aliceId, "hello plain group"));
        selectConversation(panel, directId);
        selectConversation(panel, plainGroupId);
        assertTrue(findButton(panel, "Gợi ý AI").isEnabled(),
                "verified non-encrypted group with messages must allow AI");

        selectConversation(panel, directId);
        assertFalse(findButton(panel, "Gợi ý AI").isEnabled(),
                "empty direct chat has nothing to suggest from yet");
        assertTrue(chatDao.insertMessage(directId, bobId, "hi alice"));
        selectConversation(panel, plainGroupId);
        selectConversation(panel, directId);
        assertTrue(findButton(panel, "Gợi ý AI").isEnabled(),
                "direct chat with messages must allow AI");
    }

    @Test
    void multiSelectBarAppearsWithDeleteActionAndHasClearExit() throws Exception {
        AuthServiceImplement authService = new AuthServiceImplement(
                userDao, new SessionDaoImplement(), new PasswordResetRequestDaoImplement(),
                new JdbcTransactionManager(), (email, temporaryPassword) -> { }, Clock.systemUTC());
        int aliceId = registerWithKeys(authService, "Multi Alice");
        int bobId = registerWithKeys(authService, "Multi Bob");
        assertTrue(authService.login(usernameById(aliceId), "password123"));

        int directId = chatDao.createOrOpenDirectConversation(aliceId, bobId);
        createdConversationIds.add(directId);
        assertTrue(chatDao.insertMessage(directId, bobId, "pick me to delete"));

        AtomicReference<ChatMainPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(new ChatMainPanel(new MetadataFakeLlm())));
        ChatMainPanel panel = panelRef.get();
        selectConversation(panel, directId);

        JButton deleteButton = findButton(panel, "Xóa các tin đã chọn");
        assertFalse(deleteButton.getParent().getParent().isVisible(),
                "selection bar must be hidden outside selection mode");

        SwingUtilities.invokeAndWait(panel::enterSelectionMode);
        assertTrue(deleteButton.getParent().getParent().isVisible(), "entering selection mode must show the action bar");
        assertFalse(deleteButton.isEnabled(), "nothing selected yet: delete stays disabled");

        clickBubbleText(panel);
        assertTrue(deleteButton.isEnabled(),
                "selecting a message must enable the delete action (the user is never stuck)");

        JButton cancelButton = findButton(panel, "Hủy chọn");
        SwingUtilities.invokeAndWait(cancelButton::doClick);
        assertFalse(deleteButton.getParent().getParent().isVisible(),
                "the bar's cancel button must exit selection mode and hide the bar");
    }

    private static void clickBubbleText(ChatMainPanel panel) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ChatBubblePanel bubble = findBubble(panel);
            JTextArea area = findTextArea(bubble);
            var event = new java.awt.event.MouseEvent(area,
                    java.awt.event.MouseEvent.MOUSE_CLICKED, 0L, 0, 5, 5, 1, false,
                    java.awt.event.MouseEvent.BUTTON1);
            for (var listener : area.getMouseListeners()) {
                listener.mouseClicked(event);
            }
        });
    }

    private static ChatBubblePanel findBubble(Container root) {
        ChatBubblePanel found = findBubbleOrNull(root);
        if (found == null) {
            throw new AssertionError("no message bubble found");
        }
        return found;
    }

    private static ChatBubblePanel findBubbleOrNull(Container root) {
        for (Component component : root.getComponents()) {
            if (component instanceof ChatBubblePanel bubble) {
                return bubble;
            }
            if (component instanceof Container container) {
                ChatBubblePanel found = findBubbleOrNull(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JTextArea findTextArea(Container root) {
        JTextArea found = findTextAreaOrNull(root);
        if (found == null) {
            throw new AssertionError("no message text area found");
        }
        return found;
    }

    private static JTextArea findTextAreaOrNull(Container root) {
        for (Component component : root.getComponents()) {
            if (component instanceof JTextArea area) {
                return area;
            }
            if (component instanceof Container container) {
                JTextArea found = findTextAreaOrNull(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private int findConversationId(int userId, String name) {
        int conversationId = chatDao.findConversationsByUserId(
                        userId, Instant.now().minus(Duration.ofMinutes(3))).stream()
                .filter(c -> c.name().equals(name))
                .findFirst().orElseThrow().conversationId();
        createdConversationIds.add(conversationId);
        return conversationId;
    }

    private static void selectConversation(ChatMainPanel panel, int conversationId) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JList<DummyUserData.DummyContact> list = findContactList(panel);
            for (int i = 0; i < list.getModel().getSize(); i++) {
                if (list.getModel().getElementAt(i).conversationId() == conversationId) {
                    list.setSelectedIndex(i);
                    return;
                }
            }
            throw new AssertionError("conversation " + conversationId + " not in contact list");
        });
    }

    @SuppressWarnings("unchecked")
    private static JList<DummyUserData.DummyContact> findContactList(Container root) {
        for (Component component : root.getComponents()) {
            if (component instanceof JList<?> list
                    && list.getModel().getSize() > 0
                    && list.getModel().getElementAt(0) instanceof DummyUserData.DummyContact) {
                return (JList<DummyUserData.DummyContact>) list;
            }
            if (component instanceof Container container) {
                JList<DummyUserData.DummyContact> found = findContactList(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text) {
        JButton found = findButtonOrNull(root, text);
        if (found == null) {
            List<String> texts = new ArrayList<>();
            collectButtonTexts(root, texts);
            throw new AssertionError("button not found: " + text + "; present buttons: " + texts);
        }
        return found;
    }

    private static JButton findButtonOrNull(Container root, String text) {
        for (Component component : root.getComponents()) {
            if (component instanceof JButton button && text.equals(button.getText())) {
                return button;
            }
            if (component instanceof Container container) {
                JButton found = findButtonOrNull(container, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void collectButtonTexts(Container root, List<String> texts) {
        for (Component component : root.getComponents()) {
            if (component instanceof JButton button) {
                texts.add(button.getText());
            }
            if (component instanceof Container container) {
                collectButtonTexts(container, texts);
            }
        }
    }

    private int registerWithKeys(AuthServiceImplement authService, String fullName) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10)
                + (counter++);
        String username = "itllm_" + suffix;
        String email = "itllm_" + suffix + "@example.com";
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

    private static void execute(Connection connection, String sql, int... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setInt(i + 1, parameters[i]);
            }
            statement.executeUpdate();
        }
    }
}
