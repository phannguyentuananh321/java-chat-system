package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.service.UserServiceFactory;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Hộp thoại Modal: Tạo nhóm chat mới.
 * Yêu cầu: Nhập tên nhóm và chọn tối thiểu 1 người bạn tham gia nhóm (Yêu cầu User 12a).
 * Người phụ trách: Thành viên B (Người dùng).
 */
public class CreateGroupDialog extends JDialog {

    private final ChatService chatService;
    private final FriendService friendService;

    private JTextField groupNameField;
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
    }

    public boolean isGroupCreated() {
        return groupCreated;
    }

    private void initUI() {
        setSize(480, 520);
        setLocationRelativeTo(getOwner());
        setLayout(new BorderLayout(15, 15));
        getContentPane().setBackground(Theme.BG_SURFACE);
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(20, 20, 20, 20));

        // 1. Header & Tên nhóm
        JPanel topPanel = new JPanel(new BorderLayout(0, 10));
        topPanel.setOpaque(false);

        JLabel titleLabel = new JLabel("TẠO NHÓM MỚI");
        titleLabel.setFont(Theme.FONT_TITLE);
        titleLabel.setForeground(Theme.PRIMARY_COLOR);

        groupNameField = new JTextField();
        groupNameField.setFont(Theme.FONT_REGULAR);
        groupNameField.putClientProperty("JTextField.placeholderText", "Nhập tên nhóm trò chuyện...");

        topPanel.add(titleLabel, BorderLayout.NORTH);
        topPanel.add(groupNameField, BorderLayout.SOUTH);
        add(topPanel, BorderLayout.NORTH);

        // 2. Danh sách bạn bè kèm Checkbox để tick chọn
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
                return column == 0; // Chỉ cho phép click checkbox ở cột 0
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

        // 3. Nút hành động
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

    /** Đánh dấu chọn sẵn một người dùng (điểm vào từ danh sách online/tìm kiếm). */
    public void selectUser(int userId) {
        for (int row = 0; row < friendsTableModel.getRowCount(); row++) {
            Object value = friendsTableModel.getValueAt(row, 1);
            if (value instanceof Number number && number.intValue() == userId) {
                friendsTableModel.setValueAt(Boolean.TRUE, row, 0);
                return;
            }
        }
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
            ok = chatService.createGroup(groupName, selectedUserIds);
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
            JOptionPane.showMessageDialog(this, "Tạo nhóm thất bại.\n- Tên nhóm không được rỗng và tối đa 100 ký tự.\n- Cần chọn ít nhất 1 người bạn.\n- Kiểm tra kết nối CSDL.", "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }
}
