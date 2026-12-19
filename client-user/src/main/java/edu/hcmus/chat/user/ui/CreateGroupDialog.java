package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserServiceFactory;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Modal dialog: create a new group chat.
 * Requirement: enter a group name and select at least 1 participant (User requirement 12a).
 * Owner: Member B (User subsystem).
 */
public class CreateGroupDialog extends JDialog {

    private final ChatService chatService;
    private final FriendService friendService;

    private JTextField groupNameField;
    private JRadioButton encryptedModeRadio;
    private SocketChatService socketChatService;
    private java.util.function.Consumer<SocketChatService.DataChanged> dataChangedListener;
    private DefaultTableModel friendsTableModel;
    private boolean groupCreated = false;

    public CreateGroupDialog(Frame owner) {
        this(owner, UserServiceFactory.getChatService(), UserServiceFactory.getFriendService());
    }

    CreateGroupDialog(Frame owner, ChatService chatService, FriendService friendService) {
        super(owner, "Tạo nhóm trò chuyện mới", true);
        this.chatService = chatService;
        this.friendService = friendService;
        initUI();
        loadFriends();
        if (chatService instanceof SocketChatService socketService) {
            this.socketChatService = socketService;
            this.dataChangedListener = changed -> {
                if ("friend".equals(changed.scope())) {
                    SwingUtilities.invokeLater(this::reloadFriendsPreservingChecks);
                }
            };
            socketService.addDataChangedListener(dataChangedListener);
        }
    }

    @Override
    public void dispose() {
        if (socketChatService != null && dataChangedListener != null) {
            socketChatService.removeDataChangedListener(dataChangedListener);
        }
        super.dispose();
    }

    /** Reloads the friend list after a remote change, keeping current checkmarks. */
    private void reloadFriendsPreservingChecks() {
        java.util.Set<Integer> checkedIds = new java.util.HashSet<>();
        for (int row = 0; row < friendsTableModel.getRowCount(); row++) {
            if (Boolean.TRUE.equals(friendsTableModel.getValueAt(row, 0))
                    && friendsTableModel.getValueAt(row, 1) instanceof Number number) {
                checkedIds.add(number.intValue());
            }
        }
        loadFriends();
        for (int row = 0; row < friendsTableModel.getRowCount(); row++) {
            if (friendsTableModel.getValueAt(row, 1) instanceof Number number
                    && checkedIds.contains(number.intValue())) {
                friendsTableModel.setValueAt(Boolean.TRUE, row, 0);
            }
        }
    }

    public boolean isGroupCreated() {
        return groupCreated;
    }

    /** True when the user chose an end-to-end encrypted group (the default). */
    boolean isEncryptedGroupSelected() {
        return encryptedModeRadio != null && encryptedModeRadio.isSelected();
    }

    private void initUI() {
        setSize(480, 580);
        setLocationRelativeTo(getOwner());
        setLayout(new BorderLayout(15, 15));
        getContentPane().setBackground(Theme.BG_SURFACE);
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(20, 20, 20, 20));

        // 1. Header & group name
        JPanel topPanel = new JPanel(new BorderLayout(0, 10));
        topPanel.setOpaque(false);

        JLabel titleLabel = new JLabel("TẠO NHÓM MỚI");
        titleLabel.setFont(Theme.FONT_TITLE);
        titleLabel.setForeground(Theme.PRIMARY_COLOR);

        groupNameField = new JTextField();
        groupNameField.setFont(Theme.FONT_REGULAR);
        groupNameField.putClientProperty("JTextField.placeholderText", "Nhập tên nhóm trò chuyện...");

        topPanel.add(titleLabel, BorderLayout.NORTH);

        JPanel nameAndModePanel = new JPanel();
        nameAndModePanel.setOpaque(false);
        nameAndModePanel.setLayout(new BoxLayout(nameAndModePanel, BoxLayout.Y_AXIS));
        nameAndModePanel.add(groupNameField);
        nameAndModePanel.add(Box.createVerticalStrut(10));

        JLabel modeLabel = new JLabel("Chế độ mã hoá:");
        modeLabel.setFont(Theme.FONT_BOLD);
        nameAndModePanel.add(modeLabel);
        nameAndModePanel.add(Box.createVerticalStrut(4));

        encryptedModeRadio = new JRadioButton(
                "Nhóm mã hoá đầu cuối (E2EE) — mã hoá trên thiết bị; không dùng được AI");
        encryptedModeRadio.setFont(Theme.FONT_REGULAR);
        encryptedModeRadio.setOpaque(false);
        JRadioButton plainModeRadio = new JRadioButton(
                "Nhóm thông thường — server có thể đọc nội dung tin nhắn; dùng được AI");
        plainModeRadio.setFont(Theme.FONT_REGULAR);
        plainModeRadio.setOpaque(false);
        ButtonGroup modeGroup = new ButtonGroup();
        modeGroup.add(encryptedModeRadio);
        modeGroup.add(plainModeRadio);
        encryptedModeRadio.setSelected(true);
        nameAndModePanel.add(encryptedModeRadio);
        nameAndModePanel.add(plainModeRadio);

        topPanel.add(nameAndModePanel, BorderLayout.SOUTH);
        add(topPanel, BorderLayout.NORTH);

        // 2. Member list with checkboxes (friends preloaded; search adds anyone)
        JPanel centerPanel = new JPanel(new BorderLayout(0, 8));
        centerPanel.setOpaque(false);

        JLabel selectLabel = new JLabel("Chọn người tham gia (Tối thiểu 1 thành viên):");
        selectLabel.setFont(Theme.FONT_BOLD);

        JPanel searchPanel = new JPanel(new BorderLayout(8, 0));
        searchPanel.setOpaque(false);
        JTextField searchField = new JTextField();
        searchField.setFont(Theme.FONT_REGULAR);
        searchField.putClientProperty("JTextField.placeholderText",
                "Tìm theo tên đăng nhập hoặc họ tên để thêm...");
        JButton btnSearchAdd = Theme.createSecondaryButton("Tìm & thêm");
        btnSearchAdd.addActionListener(e -> handleSearchAdd(searchField));
        searchPanel.add(searchField, BorderLayout.CENTER);
        searchPanel.add(btnSearchAdd, BorderLayout.EAST);

        JPanel selectHeader = new JPanel();
        selectHeader.setOpaque(false);
        selectHeader.setLayout(new BoxLayout(selectHeader, BoxLayout.Y_AXIS));
        selectHeader.add(selectLabel);
        selectHeader.add(Box.createVerticalStrut(6));
        selectHeader.add(searchPanel);

        String[] columns = {"Chọn", "ID", "Họ và tên", "Email"};
        friendsTableModel = new DefaultTableModel(columns, 0) {
            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 0 ? Boolean.class : String.class;
            }

            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 0; // Only column 0's checkbox is clickable
            }
        };

        JTable table = new JTable(friendsTableModel);
        table.setFont(Theme.FONT_REGULAR);
        table.setRowHeight(28);
        table.getColumnModel().getColumn(0).setMaxWidth(60);
        table.getColumnModel().getColumn(1).setMaxWidth(60);

        JScrollPane scrollPane = new JScrollPane(table);
        centerPanel.add(selectHeader, BorderLayout.NORTH);
        centerPanel.add(scrollPane, BorderLayout.CENTER);
        add(centerPanel, BorderLayout.CENTER);

        // 3. Action buttons
        JPanel bottomPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        bottomPanel.setOpaque(false);

        JButton btnCancel = Theme.createSecondaryButton("Hủy bỏ");
        btnCancel.addActionListener(e -> dispose());

        JButton btnCreate = Theme.createPrimaryButton("Tạo nhóm ngay");
        btnCreate.addActionListener(e -> handleCreate());

        bottomPanel.add(btnCancel);
        bottomPanel.add(btnCreate);
        add(bottomPanel, BorderLayout.SOUTH);
    }

    /** Pre-checks one user (entry point from the online list / search results). */
    public void selectUser(int userId) {
        if (selectUserInTable(userId)) {
            return;
        }
        // Not in the loaded friends list (a stranger found by search): add the
        // row checked so "find -> create group" works in one step (rubric 9).
        try {
            var matches = friendService.searchUsers("").stream()
                    .filter(user -> user.userId() == userId)
                    .toList();
            if (!matches.isEmpty()) {
                var user = matches.get(0);
                friendsTableModel.addRow(new Object[]{Boolean.TRUE, user.userId(), user.fullName(), user.email()});
                return;
            }
        } catch (IllegalStateException ignored) {
            // Fall through to the username lookup below.
        }
        try (var connection = edu.hcmus.chat.user.dao.DatabaseConnection.getConnection();
             var stmt = connection.prepareStatement(
                     "SELECT user_id, username, full_name, email FROM users "
                             + "WHERE user_id = ? AND deleted_at IS NULL")) {
            stmt.setInt(1, userId);
            try (var rs = stmt.executeQuery()) {
                if (rs.next()) {
                    friendsTableModel.addRow(new Object[]{
                            Boolean.TRUE, rs.getInt("user_id"), rs.getString("full_name"), rs.getString("email")});
                }
            }
        } catch (Exception e) {
            System.err.println("Không tải được người dùng đã chọn cho hộp thoại tạo nhóm: " + e.getMessage());
        }
    }

    private boolean selectUserInTable(int userId) {
        for (int row = 0; row < friendsTableModel.getRowCount(); row++) {
            Object value = friendsTableModel.getValueAt(row, 1);
            if (value instanceof Number number && number.intValue() == userId) {
                friendsTableModel.setValueAt(Boolean.TRUE, row, 0);
                return true;
            }
        }
        return false;
    }

    private void handleSearchAdd(JTextField searchField) {
        try {
            var results = friendService.searchUsers(searchField.getText());
            if (results.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Không tìm thấy người dùng phù hợp.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            for (DummyUserData.DummyFriend user : results) {
                boolean alreadyListed = false;
                for (int row = 0; row < friendsTableModel.getRowCount(); row++) {
                    Object value = friendsTableModel.getValueAt(row, 1);
                    if (value instanceof Number number && number.intValue() == user.userId()) {
                        friendsTableModel.setValueAt(Boolean.TRUE, row, 0);
                        alreadyListed = true;
                        break;
                    }
                }
                if (!alreadyListed) {
                    friendsTableModel.addRow(new Object[]{
                            Boolean.TRUE,
                            user.userId(),
                            user.fullName(),
                            user.email()
                    });
                }
            }
        } catch (IllegalStateException e) {
            JOptionPane.showMessageDialog(this,
                    "Phiên đăng nhập chưa được xác minh. Vui lòng đăng nhập lại.",
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void loadFriends() {
        friendsTableModel.setRowCount(0);
        try {
            for (DummyUserData.DummyFriend f : friendService.getFriends()) {
                friendsTableModel.addRow(new Object[]{
                        false,
                        f.userId(),
                        f.fullName(),
                        f.email()
                });
            }
        } catch (IllegalStateException e) {
            JOptionPane.showMessageDialog(this,
                    "Phiên đăng nhập chưa được xác minh. Vui lòng đăng nhập lại.",
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void handleCreate() {
        String groupName = groupNameField.getText().trim();
        if (groupName.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Vui lòng nhập tên nhóm chat!", "Cảnh báo", JOptionPane.WARNING_MESSAGE);
            return;
        }

        List<Integer> selectedUserIds = new ArrayList<>();
        for (int i = 0; i < friendsTableModel.getRowCount(); i++) {
            Boolean checked = (Boolean) friendsTableModel.getValueAt(i, 0);
            if (Boolean.TRUE.equals(checked)) {
                int id = (int) friendsTableModel.getValueAt(i, 1);
                selectedUserIds.add(id);
            }
        }

        if (selectedUserIds.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Theo quy định, bạn phải chọn tối thiểu 1 người bạn để tạo nhóm!", "Cảnh báo", JOptionPane.WARNING_MESSAGE);
            return;
        }

        boolean ok;
        try {
            ok = chatService.createGroup(groupName, selectedUserIds, isEncryptedGroupSelected());
        } catch (IllegalStateException e) {
            JOptionPane.showMessageDialog(this,
                    "Phiên đăng nhập chưa được xác minh. Vui lòng đăng nhập lại.",
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (ok) {
            groupCreated = true;
            JOptionPane.showMessageDialog(this, "Đã tạo nhóm \"" + groupName + "\" thành công với " + selectedUserIds.size() + " thành viên!", "Thành công", JOptionPane.INFORMATION_MESSAGE);
            dispose();
        }
        else {
            JOptionPane.showMessageDialog(this, "Tạo nhóm thất bại.\n- Tên nhóm không được rỗng và tối đa 100 ký tự.\n- Cần chọn ít nhất 1 người bạn.\n- Nhóm mã hoá yêu cầu mọi thành viên đã có khoá công khai (đã đăng nhập ít nhất một lần); nhóm sẽ không bị hạ cấp xuống bản thường.\n- Kiểm tra kết nối CSDL.", "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }
}
