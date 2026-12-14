package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.service.SocketChatService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Group-management dialog: rename, add members by username,
 * promote/demote admins, and remove members. Authorization is enforced by the
 * Service/DAO layer (only admins may remove members); the dialog merely shows
 * the service's success/failure result.
 */
public class GroupManageDialog extends JDialog {

    private final ChatService chatService;
    private final FriendService friendService;
    private final int conversationId;

    private JTextField groupNameField;
    private JTextField addUsernameField;
    private SocketChatService socketChatService;
    private Consumer<SocketChatService.DataChanged> dataChangedListener;
    private DefaultTableModel membersModel;
    private JTable membersTable;

    public GroupManageDialog(Window owner, int conversationId, String currentTitle,
                             ChatService chatService, FriendService friendService) {
        super(owner, "Quản lý nhóm chat", ModalityType.APPLICATION_MODAL);
        this.conversationId = conversationId;
        this.chatService = Objects.requireNonNull(chatService, "chatService");
        this.friendService = Objects.requireNonNull(friendService, "friendService");
        initUI(currentTitle);
        loadMembers();
        if (chatService instanceof SocketChatService socketService) {
            this.socketChatService = socketService;
            this.dataChangedListener = changed -> {
                if ("group".equals(changed.scope()) && changed.conversationId() == conversationId) {
                    SwingUtilities.invokeLater(this::loadMembers);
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

    private void initUI(String currentTitle) {
        setSize(560, 460);
        setLocationRelativeTo(getOwner());
        setLayout(new BorderLayout(15, 15));
        setBackground(Theme.BG_SURFACE);
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(20, 20, 20, 20));

        JLabel titleLabel = Theme.createHeaderLabel("QUẢN LÝ NHÓM");
        add(titleLabel, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 10));
        center.setOpaque(false);

        JPanel renamePanel = new JPanel(new BorderLayout(8, 0));
        renamePanel.setOpaque(false);
        groupNameField = new JTextField(currentTitle == null ? "" : currentTitle);
        groupNameField.setFont(Theme.FONT_REGULAR);
        JButton btnRename = Theme.createPrimaryButton("Đổi tên nhóm");
        btnRename.addActionListener(e -> handleRename());
        renamePanel.add(groupNameField, BorderLayout.CENTER);
        renamePanel.add(btnRename, BorderLayout.EAST);
        center.add(renamePanel, BorderLayout.NORTH);

        membersModel = new DefaultTableModel(new String[]{"ID", "Tên đăng nhập", "Họ và tên", "Vai trò"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        membersTable = new JTable(membersModel);
        membersTable.setFont(Theme.FONT_REGULAR);
        membersTable.setRowHeight(28);
        membersTable.getTableHeader().setFont(Theme.FONT_BOLD);
        center.add(new JScrollPane(membersTable), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(10, 10));
        bottom.setOpaque(false);

        JPanel addPanel = new JPanel(new BorderLayout(8, 0));
        addPanel.setOpaque(false);
        addUsernameField = new JTextField();
        addUsernameField.setFont(Theme.FONT_REGULAR);
        addUsernameField.putClientProperty("JTextField.placeholderText",
                "Tên đăng nhập người cần thêm vào nhóm...");
        JButton btnAdd = Theme.createSecondaryButton("Thêm thành viên");
        btnAdd.addActionListener(e -> handleAddMember());
        addPanel.add(addUsernameField, BorderLayout.CENTER);
        addPanel.add(btnAdd, BorderLayout.EAST);
        bottom.add(addPanel, BorderLayout.NORTH);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        actions.setOpaque(false);
        JButton btnSetAdmin = Theme.createSecondaryButton("Đặt làm admin");
        btnSetAdmin.addActionListener(e -> handleSetAdmin(true));
        JButton btnUnsetAdmin = Theme.createSecondaryButton("Hạ quyền thành viên");
        btnUnsetAdmin.addActionListener(e -> handleSetAdmin(false));
        JButton btnRemove = Theme.createSecondaryButton("Xóa khỏi nhóm");
        btnRemove.setForeground(Theme.DANGER_COLOR);
        btnRemove.addActionListener(e -> handleRemoveMember());
        JButton btnClose = Theme.createSecondaryButton("Đóng");
        btnClose.addActionListener(e -> dispose());
        actions.add(btnSetAdmin);
        actions.add(btnUnsetAdmin);
        actions.add(btnRemove);
        actions.add(btnClose);
        bottom.add(actions, BorderLayout.CENTER);

        center.add(bottom, BorderLayout.SOUTH);
        add(center, BorderLayout.CENTER);
    }

    private void loadMembers() {
        membersModel.setRowCount(0);
        try {
            chatService.getConversations().stream()
                    .filter(c -> c.conversationId() == conversationId)
                    .findFirst()
                    .ifPresent(c -> groupNameField.setText(c.name()));
        } catch (IllegalStateException ignored) {
            // Title refresh is best-effort; the member list below carries the error.
        }
        try {
            for (ChatService.GroupMemberInfo member : chatService.getGroupMembers(conversationId)) {
                membersModel.addRow(new Object[]{
                        member.userId(),
                        member.username(),
                        member.fullName(),
                        "ADMIN".equals(member.memberRole()) ? "Quản trị viên" : "Thành viên"
                });
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleRename() {
        String newName = groupNameField.getText().trim();
        if (newName.isEmpty()) {
            showMessage("Vui lòng nhập tên nhóm mới.", "Cảnh báo", JOptionPane.WARNING_MESSAGE);
            return;
        }
        try {
            if (chatService.renameGroup(conversationId, newName)) {
                showMessage("Đã đổi tên nhóm thành \"" + newName + "\".", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage("Không đổi được tên nhóm.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleAddMember() {
        String username = addUsernameField.getText().trim();
        if (username.isEmpty()) {
            return;
        }
        try {
            var matches = friendService.searchUsers(username).stream()
                    .filter(user -> user.username().equalsIgnoreCase(username))
                    .toList();
            if (matches.isEmpty()) {
                showMessage("Không tìm thấy người dùng \"" + username + "\".", "Thông báo", JOptionPane.WARNING_MESSAGE);
                return;
            }
            int userId = matches.get(0).userId();
            if (chatService.addGroupMembers(conversationId, List.of(userId))) {
                addUsernameField.setText("");
                loadMembers();
                showMessage("Đã thêm thành viên vào nhóm.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage("Không thêm được thành viên này vào nhóm.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleSetAdmin(boolean admin) {
        Integer userId = selectedUserId();
        if (userId == null) {
            return;
        }
        try {
            if (chatService.setGroupMemberAdmin(conversationId, userId, admin)) {
                loadMembers();
                showMessage(admin ? "Đã đặt thành viên làm quản trị viên." : "Đã hạ quyền thành viên.",
                        "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage("Không thực hiện được thay đổi quyền quản trị.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private void handleRemoveMember() {
        Integer userId = selectedUserId();
        if (userId == null) {
            return;
        }
        int selectedRow = membersTable.getSelectedRow();
        String username = (String) membersModel.getValueAt(selectedRow, 1);
        int confirm = JOptionPane.showConfirmDialog(this,
                "Xóa " + username + " khỏi nhóm chat này?",
                "Xác nhận xóa thành viên", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            if (chatService.removeGroupMember(conversationId, userId)) {
                loadMembers();
                showMessage("Đã xóa " + username + " khỏi nhóm.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                showMessage("Không xóa được thành viên này. Chỉ quản trị viên mới có quyền xóa thành viên.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            showSessionError();
        }
    }

    private Integer selectedUserId() {
        int selectedRow = membersTable.getSelectedRow();
        if (selectedRow < 0) {
            showMessage("Vui lòng chọn một thành viên trong danh sách!", "Thông báo", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return ((Number) membersModel.getValueAt(selectedRow, 0)).intValue();
    }

    private void showSessionError() {
        showMessage("Phiên đăng nhập chưa được xác minh. Vui lòng đăng nhập lại.",
                "Lỗi", JOptionPane.ERROR_MESSAGE);
    }

    /** Message-display seam so tests can record instead of showing modal dialogs. */
    protected void showMessage(String message, String title, int messageType) {
        JOptionPane.showMessageDialog(this, message, title, messageType);
    }
}
