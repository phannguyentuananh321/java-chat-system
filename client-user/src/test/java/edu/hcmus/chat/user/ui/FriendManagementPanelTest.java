package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.session.SessionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Tests FriendManagementPanel wiring with fake services: the online-friends tab
 * exists and filters, the Message button really opens a conversation
 * and passes the conversationId back to the chat screen via callback.
 */
class FriendManagementPanelTest {

    private FakeFriendService friendService;
    private FakeChatService chatService;
    private JFrame frame;

    @BeforeEach
    void setUp() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Swing panel tests require a display");
        SessionContext.signOut();
        SessionContext.signIn(7, "alice", 99L);
        friendService = new FakeFriendService();
        chatService = new FakeChatService();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (frame != null) {
            runOnEdt(frame::dispose);
        }
        SessionContext.signOut();
    }

    @Test
    void onlineTabChatButtonOpensDirectConversationViaCallback() throws Exception {
        AtomicReference<Integer> callbackConversationId = new AtomicReference<>();

        runOnEdt(() -> {
            FriendManagementPanel panel = new FriendManagementPanel(friendService, chatService);
            panel.setOnChatRequested(callbackConversationId::set);
            frame = new JFrame("test");
            frame.setContentPane(panel);
        });

        JTabbedPane tabbedPane = callOnEdt(() -> findComponent(frame.getContentPane(), JTabbedPane.class));
        assertEquals(4, tabbedPane.getTabCount(), "phải có tab Bạn bè, Bạn bè online, Lời mời và Đã chặn");

        runOnEdt(() -> tabbedPane.setSelectedIndex(1));
        Component onlineTab = callOnEdt(() -> tabbedPane.getComponentAt(1));
        JTable onlineTable = callOnEdt(() -> findComponent(onlineTab, JTable.class));

        assertEquals(1, onlineTable.getModel().getRowCount(), "tab online chỉ chứa bạn đang online");
        assertEquals("bob", onlineTable.getModel().getValueAt(0, 1));

        runOnEdt(() -> onlineTable.setRowSelectionInterval(0, 0));
        JButton chatButton = callOnEdt(() -> findButton(onlineTab, "Nhắn tin"));
        runOnEdt(chatButton::doClick);

        assertEquals(8, chatService.lastOtherUserId.get(),
                "nút Nhắn tin phải mở hội thoại với đúng người bạn đã chọn");
        assertEquals(42, callbackConversationId.get(),
                "conversationId phải được chuyển về màn hình chat chính qua callback");
    }

    @Test
    void onlineFilterIsPassedToService() throws Exception {
        runOnEdt(() -> {
            FriendManagementPanel panel = new FriendManagementPanel(friendService, chatService);
            frame = new JFrame("test");
            frame.setContentPane(panel);
        });

        JTabbedPane tabbedPane = callOnEdt(() -> findComponent(frame.getContentPane(), JTabbedPane.class));
        Component onlineTab = callOnEdt(() -> tabbedPane.getComponentAt(1));
        JTextField filterField = callOnEdt(() -> findTextField(onlineTab));

        runOnEdt(() -> filterField.setText("bo"));

        assertEquals("bo", friendService.lastOnlineFilter.get(),
                "nhập vào ô lọc của tab online phải tải lại danh sách với bộ lọc đó");
    }

    @Test
    void acceptFailureShowsErrorAndKeepsRequestRow() throws Exception {
        friendService.acceptResult = false;
        AtomicReference<RecordingFriendPanel> panelRef = new AtomicReference<>();
        runOnEdt(() -> {
            RecordingFriendPanel panel = new RecordingFriendPanel(friendService, chatService);
            panelRef.set(panel);
            frame = new JFrame("test");
            frame.setContentPane(panel);
        });
        RecordingFriendPanel panel = panelRef.get();

        JTabbedPane tabbedPane = callOnEdt(() -> findComponent(frame.getContentPane(), JTabbedPane.class));
        runOnEdt(() -> tabbedPane.setSelectedIndex(2));
        Component requestsTab = callOnEdt(() -> tabbedPane.getComponentAt(2));
        JTable requestsTable = callOnEdt(() -> findComponent(requestsTab, JTable.class));
        runOnEdt(() -> requestsTable.setRowSelectionInterval(0, 0));
        JButton acceptButton = callOnEdt(() -> findButton(requestsTab, "Đồng ý kết bạn"));
        runOnEdt(acceptButton::doClick);

        assertEquals(1, friendService.acceptCalls.get());
        assertEquals(List.of("Không chấp nhận được lời mời kết bạn này."), panel.messages,
                "service trả false phải hiện lỗi, không báo thành công giả");
        assertEquals(1, requestsTable.getModel().getRowCount(), "dòng lời mời không được xoá oan");
    }

    @Test
    void unfriendFailureShowsErrorAndKeepsFriendRow() throws Exception {
        friendService.removeResult = false;
        AtomicReference<RecordingFriendPanel> panelRef = new AtomicReference<>();
        runOnEdt(() -> {
            RecordingFriendPanel panel = new RecordingFriendPanel(friendService, chatService);
            panelRef.set(panel);
            frame = new JFrame("test");
            frame.setContentPane(panel);
        });
        RecordingFriendPanel panel = panelRef.get();

        JTabbedPane tabbedPane = callOnEdt(() -> findComponent(frame.getContentPane(), JTabbedPane.class));
        Component friendsTab = callOnEdt(() -> tabbedPane.getComponentAt(0));
        JTable friendsTable = callOnEdt(() -> findComponent(friendsTab, JTable.class));
        runOnEdt(() -> friendsTable.setRowSelectionInterval(0, 0));
        JButton unfriendButton = callOnEdt(() -> findButton(friendsTab, "Hủy kết bạn"));
        runOnEdt(unfriendButton::doClick);

        assertEquals(1, friendService.removeCalls.get());
        assertEquals(List.of("Không hủy được kết bạn với Bob Nguyen."), panel.messages);
        assertEquals(2, friendsTable.getModel().getRowCount(), "dòng bạn bè không được xoá oan khi service thất bại");
    }

    @Test
    void unblockFromBlockedTabCallsServiceAndRemovesRow() throws Exception {
        AtomicReference<RecordingFriendPanel> panelRef = new AtomicReference<>();
        runOnEdt(() -> {
            RecordingFriendPanel panel = new RecordingFriendPanel(friendService, chatService);
            panelRef.set(panel);
            frame = new JFrame("test");
            frame.setContentPane(panel);
        });
        RecordingFriendPanel panel = panelRef.get();

        JTabbedPane tabbedPane = callOnEdt(() -> findComponent(frame.getContentPane(), JTabbedPane.class));
        runOnEdt(() -> tabbedPane.setSelectedIndex(3));
        Component blockedTab = callOnEdt(() -> tabbedPane.getComponentAt(3));
        JTable blockedTable = callOnEdt(() -> findComponent(blockedTab, JTable.class));

        assertEquals(1, blockedTable.getModel().getRowCount(), "tab Đã chặn phải liệt kê người đã chặn");
        runOnEdt(() -> blockedTable.setRowSelectionInterval(0, 0));
        JButton unblockButton = callOnEdt(() -> findButton(blockedTab, "Gỡ chặn (Unblock)"));
        runOnEdt(unblockButton::doClick);

        assertEquals(1, friendService.unblockCalls.get());
        assertEquals(10, friendService.lastUnblockedId.get());
        assertEquals(0, blockedTable.getModel().getRowCount(), "gỡ chặn xong dòng phải biến mất khỏi tab");
        assertEquals(List.of("Đã gỡ chặn Dave Le. Hai bên có thể kết bạn lại từ đầu."), panel.messages);
    }

    private static final class RecordingFriendPanel extends FriendManagementPanel {
        final List<String> messages = new java.util.concurrent.CopyOnWriteArrayList<>();

        RecordingFriendPanel(FakeFriendService friendService, FakeChatService chatService) {
            super(friendService, chatService);
        }

        @Override
        protected void showMessage(String message, String title, int messageType) {
            messages.add(message);
        }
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
        JButton button = findComponent(root, JButton.class);
        if (button != null && text.equals(button.getText())) {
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

    private static JTextField findTextField(Component root) {
        JTextField field = findComponent(root, JTextField.class);
        if (field != null) {
            return field;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JTextField found = findTextField(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static final class FakeFriendService implements FriendService {
        final AtomicReference<String> lastOnlineFilter = new AtomicReference<>();
        volatile boolean acceptResult = true;
        volatile boolean removeResult = true;
        final AtomicInteger acceptCalls = new AtomicInteger();
        final AtomicInteger removeCalls = new AtomicInteger();
        final AtomicInteger unblockCalls = new AtomicInteger();
        final AtomicInteger lastUnblockedId = new AtomicInteger(-1);
        volatile boolean unblockResult = true;
        final List<DummyUserData.DummyFriend> blocked = List.of(
                new DummyUserData.DummyFriend(10, "dave", "Dave Le", "dave@example.com", false));
        List<DummyUserData.DummyFriendRequest> requests = List.of(
                new DummyUserData.DummyFriendRequest(77, 8, "Bob Nguyen", "bob@example.com", "01/01/2026 09:00"));
        private final List<DummyUserData.DummyFriend> friends = List.of(
                new DummyUserData.DummyFriend(8, "bob", "Bob Nguyen", "bob@example.com", true),
                new DummyUserData.DummyFriend(9, "carol", "Carol Tran", "carol@example.com", false));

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
            lastOnlineFilter.set(nameFilter);
            return friends.stream().filter(DummyUserData.DummyFriend::isOnline).toList();
        }

        @Override
        public List<DummyUserData.DummyFriend> searchUsers(String query) {
            return List.of();
        }

        @Override
        public List<DummyUserData.DummyFriendRequest> getFriendRequests() {
            return List.of();
        }

        @Override
        public List<DummyUserData.DummyFriendRequest> getFriendRequests(String nameFilter) {
            return requests;
        }

        @Override
        public boolean sendFriendRequest(String targetUsername) {
            return true;
        }

        @Override
        public boolean acceptFriendRequest(int requestId) {
            acceptCalls.incrementAndGet();
            return acceptResult;
        }

        @Override
        public boolean rejectFriendRequest(int requestId) {
            return true;
        }

        @Override
        public boolean removeFriend(int friendId) {
            removeCalls.incrementAndGet();
            return removeResult;
        }

        @Override
        public boolean blockUser(int targetUserId) {
            return true;
        }

        @Override
        public List<DummyUserData.DummyFriend> getBlockedUsers(String nameFilter) {
            return blocked;
        }

        @Override
        public boolean unblockUser(int targetUserId) {
            unblockCalls.incrementAndGet();
            lastUnblockedId.set(targetUserId);
            return unblockResult;
        }

        @Override
        public boolean reportSpam(int reportedUserId) {
            return true;
        }
    }

    private static final class FakeChatService implements ChatService {
        final AtomicInteger lastOtherUserId = new AtomicInteger(-1);

        @Override
        public List<DummyUserData.DummyContact> getConversations() {
            return new ArrayList<>();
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
            lastOtherUserId.set(otherUserId);
            return 42;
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
