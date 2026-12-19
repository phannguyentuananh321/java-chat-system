package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.session.SessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Tests CreateGroupDialog with fake services: preselecting one user and
 * search-adding a non-friend must both check the right row in
 * the member table.
 */
class CreateGroupDialogTest {

    private FakeFriendService friendService;
    private CreateGroupDialog dialog;

    @BeforeEach
    void setUp() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Swing dialog tests require a display");
        SessionContext.signOut();
        SessionContext.signIn(7, "alice", 99L);
        friendService = new FakeFriendService();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (dialog != null) {
            runOnEdt(dialog::dispose);
        }
        SessionContext.signOut();
    }

    @Test
    void preselectedUserIsCheckedAndSearchAddsNonFriend() throws Exception {
        dialog = callOnEdt(() -> new CreateGroupDialog(null, new FakeChatService(), friendService));
        JTable table = callOnEdt(() -> findComponent(dialog.getContentPane(), JTable.class));
        DefaultTableModel model = callOnEdt(() -> (DefaultTableModel) table.getModel());

        runOnEdt(() -> dialog.selectUser(8));
        assertEquals(Boolean.TRUE, callOnEdt(() -> model.getValueAt(0, 0)),
                "selectUser phải đánh dấu chọn đúng bạn bè được truyền vào");

        JTextField searchField = callOnEdt(() -> findTextFieldByPlaceholder(
                dialog.getContentPane(), "Tìm theo tên đăng nhập hoặc họ tên để thêm..."));
        runOnEdt(() -> searchField.setText("dave"));
        JButton searchAddButton = callOnEdt(() -> findButton(dialog.getContentPane(), "Tìm & thêm"));
        runOnEdt(searchAddButton::doClick);

        boolean foundCheckedDave = callOnEdt(() -> {
            for (int row = 0; row < model.getRowCount(); row++) {
                Object id = model.getValueAt(row, 1);
                if (id instanceof Number number && number.intValue() == 10) {
                    return Boolean.TRUE.equals(model.getValueAt(row, 0));
                }
            }
            return false;
        });
        assertTrue(foundCheckedDave, "người ngoài danh sách bạn bè tìm được phải xuất hiện và được chọn sẵn");
    }

    @Test
    void encryptionModeDefaultsToE2eeAndPlainRadioCanBeSelected() throws Exception {
        dialog = callOnEdt(() -> new CreateGroupDialog(null, new FakeChatService(), friendService));

        assertTrue(callOnEdt(dialog::isEncryptedGroupSelected),
                "E2EE must be the default choice when creating a group");

        JRadioButton plainRadio = callOnEdt(() -> findRadioByTextPrefix(
                dialog.getContentPane(), "Nhóm thông thường"));
        runOnEdt(plainRadio::doClick);
        assertFalse(callOnEdt(dialog::isEncryptedGroupSelected),
                "selecting the plain radio must switch the creation mode");
    }

    @Test
    void selectUserAddsStrangerRowChecked() throws Exception {
        dialog = callOnEdt(() -> new CreateGroupDialog(null, new FakeChatService(), friendService));
        JTable table = callOnEdt(() -> findComponent(dialog.getContentPane(), JTable.class));
        DefaultTableModel model = callOnEdt(() -> (DefaultTableModel) table.getModel());
        int rowsBefore = callOnEdt(model::getRowCount);

        runOnEdt(() -> dialog.selectUser(10)); // Dave: found via search, not a loaded friend

        assertEquals(rowsBefore + 1, callOnEdt(model::getRowCount),
                "selecting a stranger must add their row instead of silently doing nothing");
        boolean daveChecked = callOnEdt(() -> {
            for (int row = 0; row < model.getRowCount(); row++) {
                Object id = model.getValueAt(row, 1);
                if (id instanceof Number number && number.intValue() == 10) {
                    return Boolean.TRUE.equals(model.getValueAt(row, 0));
                }
            }
            return false;
        });
        assertTrue(daveChecked, "the stranger's row must be pre-checked for group creation");
    }

    // ---------------------------------------------------------------- helpers

    private static <T> T callOnEdt(Callable<T> task) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(task.call());
            } catch (Throwable t) {
                error.set(t);
            }
        });
        if (error.get() != null) {
            throw new AssertionError("EDT task failed", error.get());
        }
        return result.get();
    }

    private static void runOnEdt(Runnable task) throws Exception {
        callOnEdt(() -> {
            task.run();
            return null;
        });
    }

    private static <T extends Component> T findComponent(Component root, Class<T> type) {
        if (type.isInstance(root)) {
            return type.cast(root);
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                T found = findComponent(child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JButton findButton(Component root, String text) {
        if (root instanceof JButton button && text.equals(button.getText())) {
            return button;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JButton found = findButton(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JRadioButton findRadioByTextPrefix(Component root, String prefix) {
        if (root instanceof JRadioButton radio && radio.getText() != null
                && radio.getText().startsWith(prefix)) {
            return radio;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JRadioButton found = findRadioByTextPrefix(child, prefix);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JTextField findTextFieldByPlaceholder(Component root, String placeholder) {
        if (root instanceof JTextComponent component
                && Objects.equals(placeholder, component.getClientProperty("JTextField.placeholderText"))
                && component instanceof JTextField field) {
            return field;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JTextField found = findTextFieldByPlaceholder(child, placeholder);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static final class FakeFriendService implements FriendService {
        private final List<DummyUserData.DummyFriend> friends = List.of(
                new DummyUserData.DummyFriend(8, "bob", "Bob Nguyen", "bob@example.com", true),
                new DummyUserData.DummyFriend(9, "carol", "Carol Tran", "carol@example.com", false));
        private final List<DummyUserData.DummyFriend> searched = List.of(
                new DummyUserData.DummyFriend(10, "dave", "Dave Le", "dave@example.com", true));

        @Override
        public List<DummyUserData.DummyFriend> getFriends() {
            return friends;
        }

        @Override
        public List<DummyUserData.DummyFriend> getFriends(String nameFilter) {
            return friends;
        }

        @Override
        public List<DummyUserData.DummyFriend> getOnlineFriends(String nameFilter) {
            return friends.stream().filter(DummyUserData.DummyFriend::isOnline).toList();
        }

        @Override
        public List<DummyUserData.DummyFriend> searchUsers(String query) {
            return searched;
        }

        @Override
        public List<DummyUserData.DummyFriendRequest> getFriendRequests() {
            return List.of();
        }

        @Override
        public List<DummyUserData.DummyFriendRequest> getFriendRequests(String nameFilter) {
            return List.of();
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
        public boolean blockUser(int targetUserId) {
            return true;
        }

        @Override
        public List<DummyUserData.DummyFriend> getBlockedUsers(String nameFilter) {
            return List.of();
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

    private static final class FakeChatService implements ChatService {
        @Override
        public List<DummyUserData.DummyContact> getConversations() {
            return List.of();
        }

        @Override
        public List<DummyUserData.DummyMessage> getMessages(int conversationId) {
            return List.of();
        }

        @Override
        public boolean sendMessage(int conversationId, String content) {
            return true;
        }

        @Override
        public boolean createGroup(String groupName, List<Integer> memberIds, boolean encryptedGroup) {
            return true;
        }

        @Override
        public int createOrOpenDirectConversation(int otherUserId) {
            return 1;
        }

        @Override
        public boolean clearHistory(int conversationId) {
            return true;
        }

        @Override
        public boolean deleteMessages(int conversationId, List<Long> messageIds) {
            return true;
        }

        @Override
        public List<ChatService.MessageSearchHit> searchMessages(String query, Integer conversationId) {
            return List.of();
        }

        @Override
        public boolean renameGroup(int conversationId, String newName) {
            return true;
        }

        @Override
        public boolean addGroupMembers(int conversationId, List<Integer> newUserIds) {
            return true;
        }

        @Override
        public boolean setGroupMemberAdmin(int conversationId, int targetUserId, boolean admin) {
            return true;
        }

        @Override
        public boolean removeGroupMember(int conversationId, int targetUserId) {
            return true;
        }

        @Override
        public List<ChatService.GroupMemberInfo> getGroupMembers(int conversationId) {
            return List.of();
        }
    }
}
