package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserServiceFactory;
import edu.hcmus.chat.user.session.SessionContext;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Screen: friend management and friend requests (User subsystem).
 * A JPanel with a JTabbedPane separating friends, online friends and requests.
 * Every action calls the real service and only reports
 * success when the service/database really succeeded.
 */
public class FriendManagementPanel extends JPanel {

    private final FriendService friendService;
    private final ChatService chatService;
    private Consumer<Integer> onChatRequested;
    private SocketChatService socketChatService;
    private Consumer<SocketChatService.DataChanged> dataChangedListener;

    private DefaultTableModel friendsTableModel;
    private DefaultTableModel requestsTableModel;
    private DefaultTableModel onlineTableModel;
    private DefaultTableModel blockedTableModel;
    private DefaultTableModel searchResultsModel;

    private JTextField friendsFilterField;
    private JTextField requestsFilterField;
    private JTextField onlineFilterField;
    private JTextField searchNewUserField;

    public FriendManagementPanel() {
        this(UserServiceFactory.getFriendService(), UserServiceFactory.getChatService());
    }

    FriendManagementPanel(FriendService friendService, ChatService chatService) {
        this.friendService = Objects.requireNonNull(friendService, "friendService");
        this.chatService = Objects.requireNonNull(chatService, "chatService");
        initUI();
        loadData();
        if (chatService instanceof SocketChatService socketService) {
            this.socketChatService = socketService;
            this.dataChangedListener = changed -> {
                if (("friend".equals(changed.scope()) || "presence".equals(changed.scope())
                        || "profile".equals(changed.scope())) && SessionContext.isOperational()) {
                    SwingUtilities.invokeLater(this::loadData);
                }
            };
            socketService.addDataChangedListener(dataChangedListener);
        }
    }

    /** Unregisters the realtime listener; call when the hosting window closes. */
    public void closeRealtimeUpdates() {
        if (socketChatService != null && dataChangedListener != null) {
            socketChatService.removeDataChangedListener(dataChangedListener);
        }
    }

    /** Asks the server to push a friends-refresh event to online peers (best-effort). */
    private void notifyFriendChanged() {
        if (socketChatService != null) {
            socketChatService.notifyDataChanged("friend", 0, List.of());
        }
    }

    /** Callback that opens a conversation in the main chat screen; receives the opened/created conversationId. */
    public void setOnChatRequested(Consumer<Integer> onChatRequested) {
        this.onChatRequested = onChatRequested;
    }

    private void initUI() {
        setLayout(new BorderLayout(15, 15));
        setBackground(Theme.BG_MAIN);
        setBorder(new EmptyBorder(20, 20, 20, 20));

        // 1. Header: title and user search bar
        JPanel headerPanel = new JPanel(new BorderLayout(10, 10));
        headerPanel.setOpaque(false);

        JLabel titleLabel = Theme.createHeaderLabel("QUẢN LÝ BẠN BÈ & KẾT NỐI");
        headerPanel.add(titleLabel, BorderLayout.NORTH);

        JPanel searchArea = new JPanel();
        searchArea.setOpaque(false);
        searchArea.setLayout(new BoxLayout(searchArea, BoxLayout.Y_AXIS));

        JPanel searchBar = new JPanel(new BorderLayout(8, 0));
        searchBar.setOpaque(false);
        searchNewUserField = new JTextField();
        searchNewUserField.setFont(Theme.FONT_REGULAR);
        searchNewUserField.putClientProperty("JTextField.placeholderText",
                "Tìm theo tên đăng nhập hoặc họ tên...");

        JButton btnSearch = Theme.createPrimaryButton("Tìm kiếm");
        btnSearch.addActionListener(e -> handleSearch());
        searchNewUserField.addActionListener(e -> handleSearch());

        searchBar.add(searchNewUserField, BorderLayout.CENTER);
        searchBar.add(btnSearch, BorderLayout.EAST);
        searchArea.add(searchBar);

        JTable searchTable = createTable(new String[]{"ID", "Tên đăng nhập", "Họ và tên", "Trạng thái"});
        searchResultsModel = (DefaultTableModel) searchTable.getModel();
        JScrollPane searchScroll = new JScrollPane(searchTable);
        searchScroll.setPreferredSize(new Dimension(0, 110));
        searchArea.add(Box.createVerticalStrut(8));
        searchArea.add(searchScroll);

        JPanel searchToolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        searchToolbar.setOpaque(false);
        JButton btnSendSearchRequest = Theme.createPrimaryButton("Gửi kết bạn");
        JButton btnSearchChat = Theme.createSecondaryButton("Nhắn tin");
        JButton btnSearchGroup = Theme.createSecondaryButton("Tạo nhóm");
        btnSendSearchRequest.addActionListener(e -> handleSendRequestToSelected(searchTable));
        btnSearchChat.addActionListener(e -> {
            Integer userId = selectedUserId(searchResultsModel, searchTable);
            if (userId != null) {
                openChatWith(userId);
            }
        });
        btnSearchGroup.addActionListener(e -> {
            Integer userId = selectedUserId(searchResultsModel, searchTable);
            if (userId != null) {
                openCreateGroupWith(userId);
            }
        });
        searchToolbar.add(btnSendSearchRequest);
        searchToolbar.add(btnSearchChat);
        searchToolbar.add(btnSearchGroup);
        searchArea.add(searchToolbar);

        headerPanel.add(searchArea, BorderLayout.SOUTH);
        add(headerPanel, BorderLayout.NORTH);

        // 2. Center content: JTabbedPane with 3 tabs
        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.setFont(Theme.FONT_BOLD);

        friendsTableModel = new DefaultTableModel(new String[]{"ID", "Tên đăng nhập", "Họ và tên", "Email", "Trạng thái"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        onlineTableModel = new DefaultTableModel(new String[]{"ID", "Tên đăng nhập", "Họ và tên", "Email", "Trạng thái"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        requestsTableModel = new DefaultTableModel(new String[]{"Mã lời mời", "Người gửi", "Email", "Thời gian nhận"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        blockedTableModel = new DefaultTableModel(new String[]{"ID", "Tên đăng nhập", "Họ và tên", "Email", "Trạng thái"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        tabbedPane.addTab("Danh sách bạn bè", createFriendsTab(false));
        tabbedPane.addTab("Bạn bè online", createFriendsTab(true));
        tabbedPane.addTab("Lời mời kết bạn", createRequestsTab());
        tabbedPane.addTab("Đã chặn", createBlockedTab());

        add(tabbedPane, BorderLayout.CENTER);
    }

    private JPanel createFriendsTab(boolean onlineOnly) {
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(Theme.BG_SURFACE);
        panel.setBorder(Theme.createCardBorder(12));

        JTextField filterField = new JTextField();
        filterField.setFont(Theme.FONT_REGULAR);
        filterField.putClientProperty("JTextField.placeholderText", "Lọc theo tên hoặc tên đăng nhập...");
        if (onlineOnly) {
            onlineFilterField = filterField;
        } else {
            friendsFilterField = filterField;
        }
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                loadData();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                loadData();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                loadData();
            }
        });
        panel.add(filterField, BorderLayout.NORTH);

        DefaultTableModel model = onlineOnly ? onlineTableModel : friendsTableModel;
        JTable table = createTableFromModel(model);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        toolbar.setOpaque(false);

        JButton btnChat = Theme.createPrimaryButton("Nhắn tin");
        btnChat.addActionListener(e -> {
            Integer userId = selectedUserId(model, table);
            if (userId != null) {
                openChatWith(userId);
            }
        });
        toolbar.add(btnChat);

        if (onlineOnly) {
            JButton btnCreateGroup = Theme.createSecondaryButton("Tạo nhóm");
            btnCreateGroup.addActionListener(e -> {
                Integer userId = selectedUserId(model, table);
                if (userId != null) {
                    openCreateGroupWith(userId);
                }
            });
            toolbar.add(btnCreateGroup);
        } else {
            JButton btnUnfriend = Theme.createSecondaryButton("Hủy kết bạn");
            btnUnfriend.addActionListener(e -> handleUnfriend(model, table));
            toolbar.add(btnUnfriend);
        }

        JButton btnBlock = Theme.createSecondaryButton("Chặn tài khoản (Block)");
        btnBlock.setForeground(Theme.DANGER_COLOR);
        btnBlock.addActionListener(e -> handleBlock(model, table));
        toolbar.add(btnBlock);

        panel.add(toolbar, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel createBlockedTab() {
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(Theme.BG_SURFACE);
        panel.setBorder(Theme.createCardBorder(12));

        JTable table = createTableFromModel(blockedTableModel);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        toolbar.setOpaque(false);
        JButton btnUnblock = Theme.createSecondaryButton("Gỡ chặn (Unblock)");
        btnUnblock.addActionListener(e -> handleUnblock(blockedTableModel, table));
        toolbar.add(btnUnblock);
        panel.add(toolbar, BorderLayout.SOUTH);
        return panel;
    }

    private void handleUnblock(DefaultTableModel model, JTable table) {
        Integer userId = selectedUserId(model, table);
        if (userId == null) {
            return;
        }
        int selectedRow = table.getSelectedRow();
        String name = (String) model.getValueAt(selectedRow, 2);
        try {
            if (friendService.unblockUser(userId)) {
                model.removeRow(selectedRow);
                notifyFriendChanged();
                showMessage("Đã gỡ chặn " + name + ". Hai bên có thể kết bạn lại từ đầu.",
                        "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage("Không gỡ chặn được " + name + ".", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private JPanel createRequestsTab() {
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(Theme.BG_SURFACE);
        panel.setBorder(Theme.createCardBorder(12));

        requestsFilterField = new JTextField();
        requestsFilterField.setFont(Theme.FONT_REGULAR);
        requestsFilterField.putClientProperty("JTextField.placeholderText", "Lọc theo tên người gửi...");
        requestsFilterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                loadData();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                loadData();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                loadData();
            }
        });
        panel.add(requestsFilterField, BorderLayout.NORTH);

        JTable table = createTableFromModel(requestsTableModel);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        toolbar.setOpaque(false);

        JButton btnAccept = Theme.createPrimaryButton("Đồng ý kết bạn");
        JButton btnReject = Theme.createSecondaryButton("Từ chối");

        btnAccept.addActionListener(e -> {
            Integer[] requestId = selectedRequestId(table);
            if (requestId == null) {
                return;
            }
            try {
                if (friendService.acceptFriendRequest(requestId[0])) {
                    loadData();
                    notifyFriendChanged();
                    showMessage( "Đã chấp nhận lời mời kết bạn!", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                } else {
                    showMessage( "Không chấp nhận được lời mời kết bạn này.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                }
            } catch (IllegalStateException ex) {
                showSessionError();
            }
        });

        btnReject.addActionListener(e -> {
            Integer[] requestId = selectedRequestId(table);
            if (requestId == null) {
                return;
            }
            int selectedRow = table.getSelectedRow();
            try {
                if (friendService.rejectFriendRequest(requestId[0])) {
                    requestsTableModel.removeRow(selectedRow);
                    notifyFriendChanged();
                    showMessage( "Đã từ chối lời mời kết bạn.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                } else {
                    showMessage( "Không từ chối được lời mời kết bạn này.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                }
            } catch (IllegalStateException ex) {
                showSessionError();
            }
        });

        toolbar.add(btnAccept);
        toolbar.add(btnReject);

        panel.add(toolbar, BorderLayout.SOUTH);
        return panel;
    }

    private void handleSearch() {
        try {
            var results = friendService.searchUsers(searchNewUserField.getText());
            searchResultsModel.setRowCount(0);
            for (DummyUserData.DummyFriend user : results) {
                searchResultsModel.addRow(new Object[]{
                        user.userId(),
                        user.username(),
                        user.fullName(),
                        user.isOnline() ? "● Trực tuyến" : "○ Ngoại tuyến"
                });
            }
            if (results.isEmpty()) {
                showMessage( "Không tìm thấy người dùng phù hợp.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleSendRequestToSelected(JTable searchTable) {
        int selectedRow = searchTable.getSelectedRow();
        if (selectedRow < 0) {
            showMessage( "Vui lòng chọn một người trong kết quả tìm kiếm!", "Thông báo", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String username = (String) searchResultsModel.getValueAt(selectedRow, 1);
        try {
            if (friendService.sendFriendRequest(username)) {
                notifyFriendChanged();
                showMessage( "Đã gửi lời mời kết bạn tới " + username, "Thành công", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage(
                        "Không gửi được lời mời kết bạn. Người dùng có thể đã bị chặn, đã là bạn bè hoặc đã có lời mời đang chờ.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleUnfriend(DefaultTableModel model, JTable table) {
        Integer userId = selectedUserId(model, table);
        if (userId == null) {
            return;
        }
        int selectedRow = table.getSelectedRow();
        String name = (String) model.getValueAt(selectedRow, 2);
        try {
            if (friendService.removeFriend(userId)) {
                model.removeRow(selectedRow);
                notifyFriendChanged();
                showMessage( "Đã hủy kết bạn với " + name, "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage( "Không hủy được kết bạn với " + name + ".", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleBlock(DefaultTableModel model, JTable table) {
        int selectedRow = table.getSelectedRow();
        if (selectedRow < 0) {
            showMessage( "Vui lòng chọn một người bạn trong danh sách để chặn!", "Thông báo", JOptionPane.WARNING_MESSAGE);
            return;
        }
        int id = ((Number) model.getValueAt(selectedRow, 0)).intValue();
        String name = (String) model.getValueAt(selectedRow, 2);
        int confirm = JOptionPane.showConfirmDialog(this,
                "Bạn có chắc muốn chặn " + name + "? Người này sẽ bị hủy kết bạn và không thể tìm thấy bạn.",
                "Xác nhận chặn", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            if (friendService.blockUser(id)) {
                model.removeRow(selectedRow);
                notifyFriendChanged();
                showMessage( "Đã chặn người dùng " + name, "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage( "Không chặn được người dùng " + name + ".", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void openChatWith(int otherUserId) {
        try {
            int conversationId = chatService.createOrOpenDirectConversation(otherUserId);
            if (conversationId <= 0) {
                showMessage( "Không mở được hội thoại với người dùng này.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (onChatRequested != null) {
                onChatRequested.accept(conversationId);
            }
            Window window = SwingUtilities.getWindowAncestor(this);
            if (window != null) {
                window.dispose();
            } else {
                showMessage( "Đã mở hội thoại.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void openCreateGroupWith(int preselectedUserId) {
        Integer currentUserId = SessionContext.currentUserId();
        if (currentUserId != null && preselectedUserId == currentUserId) {
            showMessage("Không thể tạo nhóm với chính tài khoản của bạn.", "Cảnh báo", JOptionPane.WARNING_MESSAGE);
            return;
        }
        Frame owner = (Frame) SwingUtilities.getWindowAncestor(this);
        CreateGroupDialog dialog = new CreateGroupDialog(owner);
        dialog.selectUser(preselectedUserId);
        dialog.setVisible(true);
    }

    private Integer selectedUserId(DefaultTableModel model, JTable table) {
        int selectedRow = table.getSelectedRow();
        if (selectedRow < 0) {
            showMessage( "Vui lòng chọn một người trong danh sách!", "Thông báo", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return ((Number) model.getValueAt(selectedRow, 0)).intValue();
    }

    private Integer[] selectedRequestId(JTable table) {
        int selectedRow = table.getSelectedRow();
        if (selectedRow < 0) {
            showMessage( "Vui lòng chọn một lời mời trong danh sách!", "Thông báo", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return new Integer[]{((Number) requestsTableModel.getValueAt(selectedRow, 0)).intValue()};
    }

    /** Message-display seam so tests can record instead of showing modal dialogs. */
    protected void showMessage(String message, String title, int messageType) {
        JOptionPane.showMessageDialog(this, message, title, messageType);
    }

    private void showSessionError() {
        showMessage(
                "Phiên đăng nhập chưa được xác minh. Vui lòng đăng nhập lại.",
                "Lỗi", JOptionPane.ERROR_MESSAGE);
    }

    private JTable createTable(String[] columns) {
        DefaultTableModel model = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        return createTableFromModel(model);
    }

    private JTable createTableFromModel(DefaultTableModel model) {
        JTable table = new JTable(model);
        table.setFont(Theme.FONT_REGULAR);
        table.setRowHeight(32);
        table.getTableHeader().setFont(Theme.FONT_BOLD);
        return table;
    }

    private void loadData() {
        try {
            loadFriendsTab();
            loadRequestsTab();
            loadOnlineTab();
            loadBlockedTab();
        } catch (IllegalStateException e) {
            friendsTableModel.setRowCount(0);
            requestsTableModel.setRowCount(0);
            onlineTableModel.setRowCount(0);
            blockedTableModel.setRowCount(0);
            showSessionError();
        }
    }

    private void loadBlockedTab() {
        blockedTableModel.setRowCount(0);
        for (DummyUserData.DummyFriend f : friendService.getBlockedUsers(null)) {
            blockedTableModel.addRow(friendRow(f));
        }
    }

    private void loadFriendsTab() {
        friendsTableModel.setRowCount(0);
        String filter = friendsFilterField == null ? null : friendsFilterField.getText();
        for (DummyUserData.DummyFriend f : friendService.getFriends(filter)) {
            friendsTableModel.addRow(friendRow(f));
        }
    }

    private void loadOnlineTab() {
        onlineTableModel.setRowCount(0);
        String filter = onlineFilterField == null ? null : onlineFilterField.getText();
        for (DummyUserData.DummyFriend f : friendService.getOnlineFriends(filter)) {
            onlineTableModel.addRow(friendRow(f));
        }
    }

    private void loadRequestsTab() {
        requestsTableModel.setRowCount(0);
        String filter = requestsFilterField == null ? null : requestsFilterField.getText();
        for (DummyUserData.DummyFriendRequest r : friendService.getFriendRequests(filter)) {
            requestsTableModel.addRow(new Object[]{
                    r.requestId(),
                    r.senderName(),
                    r.senderEmail(),
                    r.requestTime()
            });
        }
    }

    private static Object[] friendRow(DummyUserData.DummyFriend f) {
        return new Object[]{
                f.userId(),
                f.username(),
                f.fullName(),
                f.email(),
                f.isOnline() ? "● Trực tuyến" : "○ Ngoại tuyến"
        };
    }
}
