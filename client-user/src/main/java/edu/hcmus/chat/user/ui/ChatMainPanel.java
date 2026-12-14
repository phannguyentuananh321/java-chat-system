package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserServiceFactory;
import edu.hcmus.chat.user.ui.components.ChatBubblePanel;
import edu.hcmus.chat.user.ui.components.ConversationListCellRenderer;
import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Màn hình: Khung chat chính (Phân hệ Người dùng).
 * Cấu trúc 3 phân vùng chuẩn:
 * - Bên trái (WEST): Danh sách cuộc trò chuyện, tìm kiếm, nút tạo nhóm, nút quản lý bạn bè.
 * - Ở giữa (CENTER): Vùng hiển thị bong bóng chat (100% Java Swing thuần, Zero HTML).
 * - Phía dưới (SOUTH): Thanh soạn thảo và gửi tin nhắn.
 *
 * Người phụ trách: Thành viên B (Người dùng).
 */
public class ChatMainPanel extends JPanel {

    private final ChatService chatService = UserServiceFactory.getChatService();
    private final FriendService friendService = UserServiceFactory.getFriendService();

    private JButton reportSpamButton;
    private JButton groupManageButton;
    private JButton selectToggleButton;
    private JButton deleteSelectedButton;

    private DefaultListModel<DummyContact> contactListModel;
    private JList<DummyContact> contactList;

    private JLabel activeChatTitleLabel;
    private JLabel activeChatStatusLabel;
    private JPanel messageListContainer;
    private JScrollPane messageScrollPane;
    private JTextField messageInputField;
    private JTextField messageSearchField;
    private JTextField conversationSearchField;

    private DummyContact currentActiveContact;
    private final List<DummyContact> allConversations = new ArrayList<>();
    private final Set<Long> selectedMessageIds = new LinkedHashSet<>();
    private boolean selectionMode;
    private ChatBubblePanel highlightedBubble;

    public ChatMainPanel() {
        initComponents();
        if (chatService instanceof SocketChatService socketChatService) {
            socketChatService.setOnMessageReceived(this::handleIncomingMessage);
        }
        loadConversations();
    }

    private void initComponents() {
        setLayout(new BorderLayout());
        setBackground(Theme.BG_MAIN);

        // 1. Phân vùng bên trái (WEST): Chiều rộng 340px
        add(createWestSidebar(), BorderLayout.WEST);

        // 2. Phân vùng ở giữa & dưới: Khung chat chính
        add(createChatArea(), BorderLayout.CENTER);
    }

    private JPanel createWestSidebar() {
        JPanel sidebar = new JPanel(new BorderLayout(0, 10));
        sidebar.setPreferredSize(new Dimension(340, 0));
        sidebar.setBackground(Theme.BG_SURFACE);
        sidebar.setBorder(new CompoundBorder(
                new LineBorder(Theme.BORDER_COLOR, 1, false),
                new EmptyBorder(12, 10, 10, 10)
        ));

        // Header trên cùng của Sidebar: Tiêu đề + Các nút tiện ích
        JPanel topPanel = new JPanel(new BorderLayout(0, 8));
        topPanel.setOpaque(false);

        JLabel appTitle = new JLabel("Đoạn chat");
        appTitle.setFont(Theme.FONT_TITLE);
        appTitle.setForeground(Theme.TEXT_DARK);

        JPanel headerButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headerButtons.setOpaque(false);

        JButton btnNewGroup = new JButton("+ Nhóm");
        btnNewGroup.setFont(Theme.FONT_REGULAR);
        btnNewGroup.setFocusPainted(false);
        btnNewGroup.addActionListener(e -> {
            Frame topFrame = (Frame) SwingUtilities.getWindowAncestor(this);
            CreateGroupDialog dialog = new CreateGroupDialog(topFrame);
            dialog.setVisible(true);
            if (dialog.isGroupCreated()) {
                loadConversations();
            }
        });

        JButton btnFriends = new JButton("Bạn bè");
        btnFriends.setFont(Theme.FONT_REGULAR);
        btnFriends.setFocusPainted(false);
        btnFriends.addActionListener(e -> {
            JFrame friendFrame = new JFrame("Quản lý bạn bè & Lời mời kết bạn");
            friendFrame.setSize(850, 550);
            friendFrame.setLocationRelativeTo(this);
            FriendManagementPanel friendPanel = new FriendManagementPanel();
            friendPanel.setOnChatRequested(conversationId -> {
                loadConversations();
                selectConversationById(conversationId);
            });
            friendFrame.setContentPane(friendPanel);
            friendFrame.setVisible(true);
        });

        headerButtons.add(btnNewGroup);
        headerButtons.add(btnFriends);

        topPanel.add(appTitle, BorderLayout.WEST);
        topPanel.add(headerButtons, BorderLayout.EAST);

        // Ô lọc cuộc trò chuyện theo tên + nút tìm tin nhắn trên mọi hội thoại
        conversationSearchField = new JTextField();
        conversationSearchField.setFont(Theme.FONT_REGULAR);
        conversationSearchField.putClientProperty("JTextField.placeholderText", "Tìm kiếm bạn bè, nhóm...");
        conversationSearchField.putClientProperty("JTextField.showClearButton", true);
        conversationSearchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyConversationFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyConversationFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyConversationFilter();
            }
        });

        JButton btnGlobalSearch = Theme.createSecondaryButton("Tìm tin nhắn (tất cả)");
        btnGlobalSearch.addActionListener(e -> searchAllConversations());

        JPanel searchArea = new JPanel(new BorderLayout(0, 6));
        searchArea.setOpaque(false);
        searchArea.add(conversationSearchField, BorderLayout.CENTER);
        searchArea.add(btnGlobalSearch, BorderLayout.SOUTH);
        topPanel.add(searchArea, BorderLayout.SOUTH);

        sidebar.add(topPanel, BorderLayout.NORTH);

        // Danh sách các cuộc trò chuyện (JList + Custom Renderer)
        contactListModel = new DefaultListModel<>();
        contactList = new JList<>(contactListModel);
        contactList.setCellRenderer(new ConversationListCellRenderer());
        contactList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        contactList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                DummyContact selected = contactList.getSelectedValue();
                if (selected != null) {
                    selectConversation(selected);
                }
            }
        });

        JScrollPane scrollPane = new JScrollPane(contactList);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        sidebar.add(scrollPane, BorderLayout.CENTER);

        return sidebar;
    }

    private JPanel createChatArea() {
        JPanel chatPanel = new JPanel(new BorderLayout());
        chatPanel.setBackground(Theme.BG_MAIN);

        // 1. Header cuộc trò chuyện đang mở (NORTH)
        JPanel chatHeader = new JPanel(new BorderLayout(10, 6));
        chatHeader.setPreferredSize(new Dimension(0, 96));
        chatHeader.setBackground(Theme.BG_SURFACE);
        chatHeader.setBorder(new CompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER_COLOR),
                new EmptyBorder(8, 20, 8, 20)
        ));

        JPanel titleContainer = new JPanel(new GridLayout(2, 1, 0, 2));
        titleContainer.setOpaque(false);

        activeChatTitleLabel = new JLabel("Chọn cuộc trò chuyện");
        activeChatTitleLabel.setFont(Theme.FONT_SUBTITLE);
        activeChatTitleLabel.setForeground(Theme.TEXT_DARK);

        activeChatStatusLabel = new JLabel("Đang ngoại tuyến");
        activeChatStatusLabel.setFont(Theme.FONT_SMALL);
        activeChatStatusLabel.setForeground(Theme.TEXT_MUTED);

        titleContainer.add(activeChatTitleLabel);
        titleContainer.add(activeChatStatusLabel);
        chatHeader.add(titleContainer, BorderLayout.WEST);

        reportSpamButton = Theme.createSecondaryButton("Báo cáo spam");
        reportSpamButton.addActionListener(e -> handleReportSpam());
        reportSpamButton.setVisible(false);

        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headerActions.setOpaque(false);
        selectToggleButton = Theme.createSecondaryButton("Chọn tin nhắn");
        selectToggleButton.setEnabled(false);
        selectToggleButton.addActionListener(e -> toggleSelectionMode());
        deleteSelectedButton = Theme.createSecondaryButton("Xóa đã chọn");
        deleteSelectedButton.setEnabled(false);
        deleteSelectedButton.addActionListener(e -> handleDeleteSelectedMessages());
        groupManageButton = Theme.createSecondaryButton("Quản lý nhóm");
        groupManageButton.addActionListener(e -> openGroupManage());
        groupManageButton.setVisible(false);
        headerActions.add(selectToggleButton);
        headerActions.add(deleteSelectedButton);
        headerActions.add(groupManageButton);
        headerActions.add(reportSpamButton);
        chatHeader.add(headerActions, BorderLayout.EAST);

        JPanel chatTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        chatTools.setOpaque(false);
        messageSearchField = new JTextField();
        messageSearchField.setFont(Theme.FONT_REGULAR);
        messageSearchField.setPreferredSize(new Dimension(220, 28));
        messageSearchField.putClientProperty("JTextField.placeholderText", "Tìm chuỗi trong đoạn chat này...");
        JButton btnSearchInChat = Theme.createSecondaryButton("Tìm trong đoạn chat");
        btnSearchInChat.addActionListener(e -> searchInCurrentConversation());
        JButton btnClearHistory = Theme.createSecondaryButton("Xóa lịch sử");
        btnClearHistory.addActionListener(e -> handleClearHistory());
        chatTools.add(messageSearchField);
        chatTools.add(btnSearchInChat);
        chatTools.add(btnClearHistory);
        chatHeader.add(chatTools, BorderLayout.SOUTH);

        chatPanel.add(chatHeader, BorderLayout.NORTH);

        // 2. Vùng hiển thị tin nhắn (CENTER)
        messageListContainer = new JPanel();
        messageListContainer.setLayout(new BoxLayout(messageListContainer, BoxLayout.Y_AXIS));
        messageListContainer.setBackground(Theme.BG_MAIN);
        messageListContainer.setBorder(new EmptyBorder(10, 10, 10, 10));

        messageScrollPane = new JScrollPane(messageListContainer);
        messageScrollPane.setBorder(BorderFactory.createEmptyBorder());
        messageScrollPane.getVerticalScrollBar().setUnitIncrement(16);
        chatPanel.add(messageScrollPane, BorderLayout.CENTER);

        // 3. Thanh nhập liệu tin nhắn (SOUTH)
        JPanel inputBar = new JPanel(new BorderLayout(10, 0));
        inputBar.setPreferredSize(new Dimension(0, 65));
        inputBar.setBackground(Theme.BG_SURFACE);
        inputBar.setBorder(new CompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER_COLOR),
                new EmptyBorder(10, 20, 10, 20)
        ));

        messageInputField = new JTextField();
        messageInputField.setFont(Theme.FONT_REGULAR);
        messageInputField.putClientProperty("JTextField.placeholderText", "Nhập tin nhắn của bạn (Enter để gửi)...");
        messageInputField.addActionListener(e -> handleSendMessage());

        JButton btnSend = Theme.createPrimaryButton("Gửi");
        btnSend.addActionListener(e -> handleSendMessage());

        inputBar.add(messageInputField, BorderLayout.CENTER);
        inputBar.add(btnSend, BorderLayout.EAST);

        chatPanel.add(inputBar, BorderLayout.SOUTH);
        return chatPanel;
    }

    private void loadConversations() {
        List<DummyContact> conversations;
        try {
            conversations = chatService.getConversations();
        } catch (IllegalStateException e) {
            allConversations.clear();
            contactListModel.clear();
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
            return;
        }
        allConversations.clear();
        allConversations.addAll(conversations);
        applyConversationFilter();
    }

    private void applyConversationFilter() {
        String query = conversationSearchField == null ? "" : conversationSearchField.getText().trim().toLowerCase();
        contactListModel.clear();
        for (DummyContact contact : allConversations) {
            if (query.isEmpty() || contact.name().toLowerCase().contains(query)) {
                contactListModel.addElement(contact);
            }
        }
        if (!contactListModel.isEmpty() && contactList != null) {
            contactList.setSelectedIndex(0);
        }
    }

    /** Tin nhắn mới tới qua socket: tải lại danh sách và nạp lại hội thoại đang mở nếu đúng hội thoại đó. */
    private void handleIncomingMessage(int conversationId) {
        if (conversationId <= 0) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            int currentConversationId = currentActiveContact == null ? -1 : currentActiveContact.conversationId();
            loadConversations();
            if (currentConversationId == conversationId) {
                selectConversationById(conversationId);
            }
        });
    }

    private void selectConversationById(int conversationId) {
        for (int i = 0; i < contactListModel.getSize(); i++) {
            if (contactListModel.getElementAt(i).conversationId() == conversationId) {
                contactList.setSelectedIndex(i);
                contactList.ensureIndexIsVisible(i);
                return;
            }
        }
    }

    private void selectConversation(DummyContact contact) {
        this.currentActiveContact = contact;
        selectedMessageIds.clear();
        selectionMode = false;
        if (highlightedBubble != null) {
            highlightedBubble.setHighlighted(false);
            highlightedBubble = null;
        }
        if (selectToggleButton != null) {
            selectToggleButton.setEnabled(true);
            selectToggleButton.setText("Chọn tin nhắn");
        }
        if (deleteSelectedButton != null) {
            deleteSelectedButton.setEnabled(false);
            deleteSelectedButton.setText("Xóa đã chọn");
        }
        activeChatTitleLabel.setText(contact.name());

        if (contact.isGroup()) {
            activeChatStatusLabel.setText("Nhóm trò chuyện • 4 thành viên");
            activeChatStatusLabel.setForeground(Theme.PRIMARY_COLOR);
        } else if (contact.isOnline()) {
            activeChatStatusLabel.setText("● Đang hoạt động");
            activeChatStatusLabel.setForeground(Theme.SUCCESS_COLOR);
        } else {
            activeChatStatusLabel.setText("○ Ngoại tuyến");
            activeChatStatusLabel.setForeground(Theme.TEXT_MUTED);
        }

        if (reportSpamButton != null) {
            boolean directChat = !contact.isGroup() && contact.otherUserId() > 0;
            reportSpamButton.setVisible(directChat);
            reportSpamButton.setEnabled(directChat);
            reportSpamButton.setText("Báo cáo spam");
        }
        if (groupManageButton != null) {
            groupManageButton.setVisible(contact.isGroup());
        }

        // Tải danh sách bong bóng tin nhắn riêng cho cuộc trò chuyện này
        messageListContainer.removeAll();
        List<DummyMessage> messages;
        try {
            messages = chatService.getMessages(contact.conversationId());
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
            messageListContainer.revalidate();
            messageListContainer.repaint();
            return;
        }
        for (DummyMessage msg : messages) {
            ChatBubblePanel bubble = new ChatBubblePanel(
                    msg.messageId(),
                    msg.senderName(),
                    msg.content(),
                    msg.timestamp(),
                    msg.isMe()
            );
            bubble.setSelectable(false, this::toggleMessageSelection);
            messageListContainer.add(bubble);
        }

        messageListContainer.revalidate();
        messageListContainer.repaint();

        // Tự động cuộn xuống tin nhắn mới nhất
        SwingUtilities.invokeLater(() -> {
            JScrollBar vertical = messageScrollPane.getVerticalScrollBar();
            vertical.setValue(vertical.getMaximum());
        });
    }

    private void toggleSelectionMode() {
        selectionMode = !selectionMode;
        selectedMessageIds.clear();
        forEachBubble(bubble -> {
            bubble.setSelectable(selectionMode, this::toggleMessageSelection);
            bubble.setSelectedVisual(false);
        });
        selectToggleButton.setText(selectionMode ? "Hủy chọn" : "Chọn tin nhắn");
        updateDeleteSelectedButton();
    }

    private void toggleMessageSelection(long messageId) {
        if (!selectionMode) {
            return;
        }
        if (!selectedMessageIds.remove(messageId)) {
            selectedMessageIds.add(messageId);
        }
        updateDeleteSelectedButton();
    }

    private void updateDeleteSelectedButton() {
        if (deleteSelectedButton == null) {
            return;
        }
        boolean hasSelection = !selectedMessageIds.isEmpty();
        deleteSelectedButton.setEnabled(selectionMode && hasSelection);
        deleteSelectedButton.setText(hasSelection
                ? "Xóa đã chọn (" + selectedMessageIds.size() + ")"
                : "Xóa đã chọn");
    }

    private void forEachBubble(java.util.function.Consumer<ChatBubblePanel> action) {
        for (Component component : messageListContainer.getComponents()) {
            if (component instanceof ChatBubblePanel bubble) {
                action.accept(bubble);
            }
        }
    }

    private void handleDeleteSelectedMessages() {
        if (currentActiveContact == null || selectedMessageIds.isEmpty()) {
            return;
        }
        int confirm = JOptionPane.showConfirmDialog(this,
                "Bạn có chắc muốn xóa " + selectedMessageIds.size() + " tin nhắn đã chọn khỏi lịch sử của mình?",
                "Xác nhận xóa", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            boolean deleted = chatService.deleteMessages(
                    currentActiveContact.conversationId(), List.copyOf(selectedMessageIds));
            if (deleted) {
                JOptionPane.showMessageDialog(this, "Đã xóa các tin nhắn đã chọn.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                selectConversation(currentActiveContact);
            } else {
                JOptionPane.showMessageDialog(this, "Không xóa được các tin nhắn đã chọn.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
        }
    }

    private void handleClearHistory() {
        if (currentActiveContact == null) {
            return;
        }
        int confirm = JOptionPane.showConfirmDialog(this,
                "Toàn bộ lịch sử của hội thoại này sẽ bị ẩn khỏi tầm nhìn của bạn. Tiếp tục?",
                "Xác nhận xóa lịch sử", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            boolean cleared = chatService.clearHistory(currentActiveContact.conversationId());
            if (cleared) {
                int conversationId = currentActiveContact.conversationId();
                loadConversations();
                selectConversationById(conversationId);
                JOptionPane.showMessageDialog(this, "Đã xóa lịch sử hội thoại.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                JOptionPane.showMessageDialog(this, "Không xóa được lịch sử hội thoại.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
        }
    }

    private void searchInCurrentConversation() {
        if (currentActiveContact == null) {
            return;
        }
        String query = messageSearchField.getText().trim();
        if (query.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Vui lòng nhập chuỗi cần tìm trong đoạn chat.", "Thông báo", JOptionPane.WARNING_MESSAGE);
            return;
        }
        doSearch(query, currentActiveContact.conversationId());
    }

    private void searchAllConversations() {
        String query = JOptionPane.showInputDialog(this, "Nhập chuỗi cần tìm trên tất cả hội thoại:");
        if (query == null || query.trim().isEmpty()) {
            return;
        }
        doSearch(query.trim(), null);
    }

    private void doSearch(String query, Integer conversationId) {
        List<ChatService.MessageSearchHit> hits;
        try {
            hits = chatService.searchMessages(query, conversationId);
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
            return;
        }
        showSearchResults(hits);
    }

    private void showSearchResults(List<ChatService.MessageSearchHit> hits) {
        if (hits.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Không tìm thấy tin nhắn phù hợp.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        DefaultListModel<String> model = new DefaultListModel<>();
        for (ChatService.MessageSearchHit hit : hits) {
            String preview = hit.content().length() > 80 ? hit.content().substring(0, 80) + "..." : hit.content();
            model.addElement(hit.conversationName() + " • " + hit.senderName() + " [" + hit.timestamp() + "]: " + preview);
        }
        JList<String> resultsList = new JList<>(model);
        resultsList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        JDialog dialog = new JDialog((Frame) SwingUtilities.getWindowAncestor(this), "Kết quả tìm kiếm", true);
        JButton goButton = Theme.createPrimaryButton("Đi đến tin nhắn");
        Runnable navigate = () -> {
            int selected = resultsList.getSelectedIndex();
            if (selected >= 0) {
                ChatService.MessageSearchHit hit = hits.get(selected);
                dialog.dispose();
                navigateToHit(hit);
            }
        };
        goButton.addActionListener(e -> navigate.run());
        resultsList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    navigate.run();
                }
            }
        });
        dialog.setLayout(new BorderLayout(10, 10));
        dialog.add(new JScrollPane(resultsList), BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(goButton);
        dialog.add(buttons, BorderLayout.SOUTH);
        dialog.setSize(640, 380);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void navigateToHit(ChatService.MessageSearchHit hit) {
        if (conversationSearchField != null) {
            conversationSearchField.setText("");
        }
        loadConversations();
        selectConversationById(hit.conversationId());
        SwingUtilities.invokeLater(() -> highlightMessage(hit.messageId()));
    }

    private void highlightMessage(long messageId) {
        if (highlightedBubble != null) {
            highlightedBubble.setHighlighted(false);
            highlightedBubble = null;
        }
        forEachBubble(bubble -> {
            if (bubble.getMessageId() == messageId) {
                bubble.setHighlighted(true);
                highlightedBubble = bubble;
                bubble.scrollRectToVisible(new Rectangle(
                        bubble.getX(), bubble.getY(), bubble.getWidth(), bubble.getHeight()));
            }
        });
    }

    private void openGroupManage() {
        DummyContact contact = currentActiveContact;
        if (contact == null || !contact.isGroup()) {
            return;
        }
        Frame owner = (Frame) SwingUtilities.getWindowAncestor(this);
        GroupManageDialog dialog = new GroupManageDialog(
                owner, contact.conversationId(), contact.name(), chatService, friendService);
        dialog.setVisible(true);
        loadConversations();
        selectConversationById(contact.conversationId());
    }

    private void handleReportSpam() {
        DummyContact contact = currentActiveContact;
        if (contact == null || contact.isGroup() || contact.otherUserId() <= 0) {
            return;
        }
        try {
            boolean reported = friendService.reportSpam(contact.otherUserId());
            if (reported) {
                reportSpamButton.setEnabled(false);
                reportSpamButton.setText("Đã báo cáo");
                JOptionPane.showMessageDialog(this,
                        "Đã gửi báo cáo spam.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            } else {
                JOptionPane.showMessageDialog(this,
                        "Không thể báo cáo spam người dùng này.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
        }
    }

    private void handleSendMessage() {
        String content = messageInputField.getText().trim();
        if (content.isEmpty() || currentActiveContact == null) {
            return;
        }

        try {
            chatService.sendMessage(currentActiveContact.conversationId(), content);
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
            return;
        }
        messageInputField.setText("");

        // Tải lại tin nhắn của cuộc trò chuyện đang chọn
        selectConversation(currentActiveContact);
    }
}
