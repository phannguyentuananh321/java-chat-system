package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.service.FriendService;
import edu.hcmus.chat.user.service.LlmException;
import edu.hcmus.chat.user.service.LlmService;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserProfileService;
import edu.hcmus.chat.user.service.UserServiceFactory;
import edu.hcmus.chat.user.session.SessionContext;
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
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Screen: main chat frame (User subsystem).
 * Standard three-region layout:
 * - Left (WEST): conversation list, search, create-group and friend-management buttons.
 * - Center (CENTER): chat bubble area (100% plain Java Swing, zero HTML).
 * - Bottom (SOUTH): message composition and send bar.
 *
 * Owner: Member B (User subsystem).
 */
public class ChatMainPanel extends JPanel {

    private final ChatService chatService = UserServiceFactory.getChatService();
    private final FriendService friendService = UserServiceFactory.getFriendService();
    private final AuthService authService = UserServiceFactory.getAuthService();
    private final UserProfileService profileService = UserServiceFactory.getProfileService();
    private final LlmService llmService;

    private JButton suggestButton;
    private JButton rewriteButton;
    private int llmGeneration;
    private boolean llmRequestInFlight;
    /**
     * Fail-closed AI gate for the current conversation: stays false until the
     * conversation's encryption metadata has been verified as non-encrypted,
     * so an empty E2EE group is locked exactly like one with messages.
     */
    private boolean currentConversationAiAllowed;
    private int currentConversationMessageCount;
    private final javax.swing.Timer presenceTimer =
            new javax.swing.Timer(30_000, event -> refreshConversationsIfChanged());
    private String lastConversationsSnapshot = "";
    private final Consumer<Integer> messageReceivedListener = this::handleIncomingMessage;
    private final Consumer<SocketChatService.DataChanged> dataChangedListener = this::handleDataChanged;

    private Runnable onLogoutRequested;

    private JMenuItem conversationManageItem;
    private JPanel selectionBar;
    private JLabel selectionCountLabel;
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
        this(UserServiceFactory.getLlmService());
    }

    /** Test seam: injects the LLM service instead of the factory singleton. */
    ChatMainPanel(LlmService llmService) {
        this.llmService = java.util.Objects.requireNonNull(llmService, "llmService");
        initComponents();
        getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), "exitSelectionMode");
        getActionMap().put("exitSelectionMode", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                exitSelectionMode();
            }
        });
        if (chatService instanceof SocketChatService socketChatService) {
            socketChatService.setOnMessageReceived(messageReceivedListener);
            socketChatService.addDataChangedListener(dataChangedListener);
        }
        loadConversations();
        presenceTimer.start();
    }

    private void initComponents() {
        setLayout(new BorderLayout());
        setBackground(Theme.BG_MAIN);

        // 1. Left region (WEST): 340px wide
        add(createWestSidebar(), BorderLayout.WEST);

        // 2. Center & bottom region: the main chat frame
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

        // Sidebar top header: profile menu row, then title, then utility buttons (stacked, never overlapping)
        JPanel topPanel = new JPanel();
        topPanel.setLayout(new BoxLayout(topPanel, BoxLayout.Y_AXIS));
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
            friendFrame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent e) {
                    friendPanel.closeRealtimeUpdates();
                }
            });
            friendFrame.setVisible(true);
        });

        JButton profileButton = createProfileButton();

        headerButtons.add(btnNewGroup);
        headerButtons.add(btnFriends);

        JPanel profileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        profileRow.setOpaque(false);
        profileRow.add(profileButton);

        topPanel.add(profileRow);
        topPanel.add(Box.createVerticalStrut(6));
        topPanel.add(appTitle);
        topPanel.add(Box.createVerticalStrut(6));
        topPanel.add(headerButtons);

        // Conversation name filter field + global message-search button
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
        topPanel.add(Box.createVerticalStrut(8));
        topPanel.add(searchArea);

        sidebar.add(topPanel, BorderLayout.NORTH);

        // Conversation list (JList + custom renderer)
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

        // 1. Open-conversation header (NORTH)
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

        // One compact conversation-menu button instead of a row of actions:
        // per-message operations live on the message popup (see bubble click).
        JButton conversationMenuButton = Theme.createSecondaryButton("...");
        conversationMenuButton.setFont(Theme.FONT_BOLD);
        conversationMenuButton.setToolTipText("Thao tác hội thoại");
        JPopupMenu conversationMenu = new JPopupMenu();
        conversationManageItem = new JMenuItem("Quản lý nhóm");
        conversationManageItem.addActionListener(e -> openGroupManage());
        conversationMenu.add(conversationManageItem);
        JMenuItem selectManyItem = new JMenuItem("Chọn nhiều tin nhắn để xóa");
        selectManyItem.addActionListener(e -> {
            if (selectionMode) {
                exitSelectionMode();
            } else {
                enterSelectionMode();
            }
        });
        conversationMenu.add(selectManyItem);
        JMenuItem clearHistoryItem = new JMenuItem("Xóa toàn bộ lịch sử chat");
        clearHistoryItem.addActionListener(e -> handleClearHistory());
        conversationMenu.add(clearHistoryItem);
        conversationMenuButton.addActionListener(e ->
                conversationMenu.show(conversationMenuButton, 0, conversationMenuButton.getHeight()));

        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        headerActions.setOpaque(false);
        headerActions.add(conversationMenuButton);
        chatHeader.add(headerActions, BorderLayout.EAST);

        JPanel chatTools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        chatTools.setOpaque(false);
        messageSearchField = new JTextField();
        messageSearchField.setFont(Theme.FONT_REGULAR);
        messageSearchField.setPreferredSize(new Dimension(260, 28));
        messageSearchField.putClientProperty("JTextField.placeholderText", "Tìm chuỗi trong đoạn chat này...");
        JButton btnSearchInChat = Theme.createSecondaryButton("Tìm trong đoạn chat");
        btnSearchInChat.addActionListener(e -> searchInCurrentConversation());
        chatTools.add(messageSearchField);
        chatTools.add(btnSearchInChat);
        chatHeader.add(chatTools, BorderLayout.SOUTH);

        chatPanel.add(chatHeader, BorderLayout.NORTH);

        // 2. Message display area (CENTER)
        messageListContainer = new JPanel();
        messageListContainer.setLayout(new BoxLayout(messageListContainer, BoxLayout.Y_AXIS));
        messageListContainer.setBackground(Theme.BG_MAIN);
        messageListContainer.setBorder(new EmptyBorder(10, 10, 10, 10));

        messageScrollPane = new JScrollPane(messageListContainer);
        messageScrollPane.setBorder(BorderFactory.createEmptyBorder());
        messageScrollPane.getVerticalScrollBar().setUnitIncrement(16);
        chatPanel.add(messageScrollPane, BorderLayout.CENTER);

        // 3. Message input bar (SOUTH)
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

        suggestButton = Theme.createSecondaryButton("Gợi ý AI");
        suggestButton.addActionListener(e -> handleSuggestReplies());
        rewriteButton = Theme.createSecondaryButton("Sửa bằng AI");
        rewriteButton.addActionListener(e -> handleRewriteDraft());
        messageInputField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refreshLlmButtons();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refreshLlmButtons();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refreshLlmButtons();
            }
        });

        JPanel inputActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        inputActions.setOpaque(false);
        inputActions.add(suggestButton);
        inputActions.add(rewriteButton);
        inputActions.add(btnSend);

        inputBar.add(messageInputField, BorderLayout.CENTER);
        inputBar.add(inputActions, BorderLayout.EAST);
        refreshLlmButtons();

        // Contextual multi-select bar: only visible in selection mode, right
        // above the input row, so the delete/exit actions are always obvious.
        selectionBar = new JPanel(new BorderLayout(10, 0));
        selectionBar.setOpaque(true);
        selectionBar.setBackground(Theme.BG_SURFACE);
        selectionBar.setBorder(new CompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.BORDER_COLOR),
                new EmptyBorder(6, 20, 6, 20)));
        selectionCountLabel = new JLabel("Chế độ chọn nhiều tin nhắn:");
        selectionCountLabel.setToolTipText("Bấm vào từng tin nhắn để chọn/bỏ chọn, rồi bấm Xóa các tin đã chọn");
        selectionCountLabel.setFont(Theme.FONT_REGULAR);
        selectionBar.add(selectionCountLabel, BorderLayout.WEST);
        deleteSelectedButton = Theme.createSecondaryButton("Xóa các tin đã chọn");
        deleteSelectedButton.setEnabled(false);
        deleteSelectedButton.addActionListener(e -> handleDeleteSelectedMessages());
        JButton cancelSelectionButton = Theme.createSecondaryButton("Hủy chọn");
        cancelSelectionButton.addActionListener(e -> exitSelectionMode());
        JPanel selectionActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        selectionActions.setOpaque(false);
        selectionActions.add(cancelSelectionButton);
        selectionActions.add(deleteSelectedButton);
        selectionBar.add(selectionActions, BorderLayout.EAST);
        selectionBar.setVisible(false);

        JPanel southContainer = new JPanel(new BorderLayout());
        southContainer.setOpaque(false);
        southContainer.add(selectionBar, BorderLayout.NORTH);
        southContainer.add(inputBar, BorderLayout.CENTER);
        chatPanel.add(southContainer, BorderLayout.SOUTH);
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
        lastConversationsSnapshot = snapshotOf(allConversations);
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

    /** A new message arrived over the socket: reload the list and the open conversation if it matches. */
    private void handleIncomingMessage(int conversationId) {
        if (conversationId <= 0) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            int currentConversationId = currentActiveContact == null ? -1 : currentActiveContact.conversationId();
            loadConversations();
            if (currentConversationId > 0) {
                // Reloading auto-selects the first row; restore the open
                // conversation so a background message never yanks selection.
                selectConversationById(currentConversationId);
            }
        });
    }

    /** Unregisters realtime listeners; invoked when this panel leaves the display hierarchy. */
    /**
     * Periodic presence refresh: online flags derived from the 3-minute
     * last_seen window expire with time alone (no event fires), so poll the
     * conversation list snapshot every 30s and reload only when it changed.
     * Also keeps the list fresh in JDBC-fallback mode.
     */
    private void refreshConversationsIfChanged() {
        if (!SessionContext.isOperational()) {
            return;
        }
        try {
            var fresh = chatService.getConversations();
            if (snapshotOf(fresh).equals(lastConversationsSnapshot)) {
                return;
            }
            int currentId = currentActiveContact == null ? -1 : currentActiveContact.conversationId();
            loadConversations();
            if (currentId > 0) {
                selectConversationById(currentId);
            }
        } catch (IllegalStateException ignored) {
            // Session becomes unverifiable between polls; the monitor handles it.
        }
    }

    private static String snapshotOf(List<DummyContact> contacts) {
        StringBuilder snapshot = new StringBuilder();
        for (DummyContact contact : contacts) {
            snapshot.append(contact.conversationId()).append('|')
                    .append(contact.isOnline()).append('|')
                    .append(contact.unreadCount()).append('|')
                    .append(contact.lastMessage()).append(';');
        }
        return snapshot.toString();
    }

    void closeRealtimeUpdates() {
        presenceTimer.stop();
        if (chatService instanceof SocketChatService socketChatService) {
            socketChatService.removeDataChangedListener(dataChangedListener);
            socketChatService.setOnMessageReceived(null);
        }
    }

    @Override
    public void removeNotify() {
        closeRealtimeUpdates();
        super.removeNotify();
    }

    /**
     * A non-message change was pushed (friend accepted, group membership or
     * title changed, a conversation created for me, someone logged in):
     * reload the conversation list and restore the open conversation,
     * whose header/member count may also have changed.
     */
    private void handleDataChanged(SocketChatService.DataChanged changed) {
        SwingUtilities.invokeLater(() -> {
            int currentConversationId = currentActiveContact == null ? -1 : currentActiveContact.conversationId();
            loadConversations();
            if (currentConversationId <= 0) {
                return;
            }
            if (changed.conversationId() == currentConversationId) {
                for (int i = 0; i < contactListModel.getSize(); i++) {
                    DummyContact fresh = contactListModel.getElementAt(i);
                    if (fresh.conversationId() == currentConversationId) {
                        selectConversation(fresh);
                        return;
                    }
                }
                // No longer in the list (removed from this group): evict the
                // stale conversation from view instead of leaving it open.
                llmGeneration++;
                currentConversationAiAllowed = false;
                currentConversationMessageCount = 0;
                currentActiveContact = null;
                messageListContainer.removeAll();
                messageListContainer.revalidate();
                messageListContainer.repaint();
                activeChatTitleLabel.setText("Hội thoại");
                activeChatStatusLabel.setText("Bạn không còn là thành viên của hội thoại này");
                refreshLlmButtons();
                return;
            }
            selectConversationById(currentConversationId);
        });
    }

    /** Sau khi tin nhắn đã được tải (và đánh dấu đã đọc ở DAO), xoá badge chưa đọc của hội thoại trong danh sách. */
    private void markContactReadInList(int conversationId) {
        for (int i = 0; i < contactListModel.getSize(); i++) {
            DummyContact existing = contactListModel.getElementAt(i);
            if (existing.conversationId() == conversationId && existing.unreadCount() != 0) {
                DummyContact readCopy = new DummyContact(
                        existing.conversationId(), existing.name(), existing.lastMessage(), existing.lastTime(),
                        existing.isGroup(), existing.isOnline(), 0, existing.otherUserId(),
                        existing.lastMessageEncrypted(), existing.lastMessageKeyVersion(), existing.lastMessageNonce());
                contactListModel.set(i, readCopy);
                if (currentActiveContact != null && currentActiveContact.conversationId() == conversationId) {
                    currentActiveContact = readCopy;
                }
                return;
            }
        }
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
        // Any LLM result still in flight belongs to the previous conversation now.
        llmGeneration++;
        currentConversationAiAllowed = false;
        currentConversationMessageCount = 0;
        if (selectionBar != null) {
            selectionBar.setVisible(false);
            revalidateSelectionBar();
        }
        this.currentActiveContact = contact;
        refreshLlmButtons();
        selectedMessageIds.clear();
        selectionMode = false;
        if (highlightedBubble != null) {
            highlightedBubble.setHighlighted(false);
            highlightedBubble = null;
        }
        activeChatTitleLabel.setText(contact.name());

        if (contact.isGroup()) {
            int memberCount;
            try {
                memberCount = chatService.getGroupMembers(contact.conversationId()).size();
            } catch (IllegalStateException e) {
                activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
                activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
                return;
            }
            activeChatStatusLabel.setText("Nhóm trò chuyện • " + memberCount + " thành viên");
            activeChatStatusLabel.setForeground(Theme.PRIMARY_COLOR);
        } else if (contact.isOnline()) {
            activeChatStatusLabel.setText("● Đang hoạt động");
            activeChatStatusLabel.setForeground(Theme.SUCCESS_COLOR);
        } else {
            activeChatStatusLabel.setText("○ Ngoại tuyến");
            activeChatStatusLabel.setForeground(Theme.TEXT_MUTED);
        }

        if (conversationManageItem != null) {
            conversationManageItem.setVisible(contact.isGroup());
        }

        // Load this conversation's bubble list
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
        markContactReadInList(contact.conversationId());
        boolean metadataAllowsAi;
        try {
            metadataAllowsAi = llmService.isUsableForConversation(contact.conversationId());
        } catch (RuntimeException e) {
            metadataAllowsAi = false;
        }
        currentConversationAiAllowed = metadataAllowsAi
                && messages.stream().noneMatch(DummyMessage::encrypted);
        currentConversationMessageCount = messages.size();
        refreshLlmButtons();
        for (DummyMessage msg : messages) {
            ChatBubblePanel bubble = new ChatBubblePanel(
                    msg.messageId(),
                    msg.senderId(),
                    msg.senderName(),
                    msg.content(),
                    msg.timestamp(),
                    msg.isMe()
            );
            bubble.setSelectable(false, this::toggleMessageSelection);
            bubble.setOnPopupRequest(event -> showMessagePopup(bubble, event));
            messageListContainer.add(bubble);
        }

        messageListContainer.revalidate();
        messageListContainer.repaint();

        // Auto-scroll to the newest message
        SwingUtilities.invokeLater(() -> {
            JScrollBar vertical = messageScrollPane.getVerticalScrollBar();
            vertical.setValue(vertical.getMaximum());
        });
    }

    void enterSelectionMode() {
        if (selectionMode || currentActiveContact == null) {
            return;
        }
        selectionMode = true;
        selectedMessageIds.clear();
        forEachBubble(bubble -> {
            bubble.setSelectable(true, this::toggleMessageSelection);
            bubble.setSelectedVisual(false);
        });
        if (selectionBar != null) {
            selectionBar.setVisible(true);
        }
        updateSelectionBar();
        revalidateSelectionBar();
    }

    void exitSelectionMode() {
        if (!selectionMode) {
            return;
        }
        selectionMode = false;
        selectedMessageIds.clear();
        forEachBubble(bubble -> {
            bubble.setSelectable(false, this::toggleMessageSelection);
            bubble.setSelectedVisual(false);
        });
        if (selectionBar != null) {
            selectionBar.setVisible(false);
        }
        updateSelectionBar();
        revalidateSelectionBar();
    }

    private void updateSelectionBar() {
        if (selectionCountLabel == null || deleteSelectedButton == null) {
            return;
        }
        int count = selectedMessageIds.size();
        selectionCountLabel.setText(count == 0
                ? "Chế độ chọn nhiều tin nhắn:"
                : "Đã chọn " + count + " tin nhắn");
        deleteSelectedButton.setEnabled(selectionMode && count > 0);
    }

    private void revalidateSelectionBar() {
        if (selectionBar != null && selectionBar.getParent() != null) {
            selectionBar.getParent().revalidate();
            selectionBar.getParent().repaint();
        }
    }

    private void toggleMessageSelection(long messageId) {
        if (!selectionMode) {
            return;
        }
        if (!selectedMessageIds.remove(messageId)) {
            selectedMessageIds.add(messageId);
        }
        updateSelectionBar();
    }

    /** Message operations live on the bubble popup, not on the cramped header bar. */
    private void showMessagePopup(ChatBubblePanel bubble, java.awt.event.MouseEvent event) {
        JPopupMenu popup = new JPopupMenu();
        if (selectionMode) {
            JMenuItem deleteSelectedItem = new JMenuItem(selectedMessageIds.isEmpty()
                    ? "Xóa các tin đã chọn"
                    : "Xóa các tin đã chọn (" + selectedMessageIds.size() + ")");
            deleteSelectedItem.setEnabled(!selectedMessageIds.isEmpty());
            deleteSelectedItem.addActionListener(e -> handleDeleteSelectedMessages());
            popup.add(deleteSelectedItem);
            popup.addSeparator();
            JMenuItem cancelItem = new JMenuItem("Hủy chọn");
            cancelItem.addActionListener(e -> exitSelectionMode());
            popup.add(cancelItem);
        } else {
            JMenuItem deleteItem = new JMenuItem("Xóa tin nhắn này");
            deleteItem.addActionListener(e -> deleteSingleMessage(bubble.getMessageId()));
            popup.add(deleteItem);
            if (!bubble.isMine() && bubble.getSenderId() > 0) {
                JMenuItem reportItem = new JMenuItem("Báo cáo spam người gửi");
                reportItem.addActionListener(e -> reportSpamForSender(bubble.getSenderId()));
                popup.add(reportItem);
            }
            popup.addSeparator();
            JMenuItem selectManyItem = new JMenuItem("Chọn nhiều tin nhắn để xóa");
            selectManyItem.addActionListener(e -> enterSelectionMode());
            popup.add(selectManyItem);
        }
        popup.show(event.getComponent(), event.getX(), event.getY());
    }

    private void deleteSingleMessage(long messageId) {
        if (currentActiveContact == null) {
            return;
        }
        int confirm = JOptionPane.showConfirmDialog(this,
                "Bạn có chắc muốn xóa tin nhắn này khỏi lịch sử của mình?",
                "Xác nhận xóa", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            boolean deleted = chatService.deleteMessages(
                    currentActiveContact.conversationId(), List.of(messageId));
            if (deleted) {
                JOptionPane.showMessageDialog(this, "Đã xóa tin nhắn.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                selectConversation(currentActiveContact);
            } else {
                JOptionPane.showMessageDialog(this, "Không xóa được tin nhắn này.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            }
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
        }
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

    /** Đăng ký hành động đăng xuất do cửa sổ chính sở hữu (dừng monitor, thu hồi phiên, quay lại màn hình đăng nhập). */
    public void setOnLogoutRequested(Runnable onLogoutRequested) {
        this.onLogoutRequested = onLogoutRequested;
    }

    private JButton createProfileButton() {
        String username = SessionContext.currentUsername();
        JButton button = new JButton("Menu", burgerMenuIcon());
        button.setFont(Theme.FONT_BOLD);
        button.setFocusPainted(false);
        button.setToolTipText(username == null || username.isBlank() ? "Tài khoản" : username);
        JPopupMenu popup = buildProfilePopup();
        button.addActionListener(e -> {
            int x = Math.max(0, button.getWidth() - popup.getPreferredSize().width);
            popup.show(button, x, button.getHeight());
        });
        return button;
    }

    private JPopupMenu buildProfilePopup() {
        JPopupMenu popup = new JPopupMenu();
        JMenuItem usernameItem = new JMenuItem("");
        usernameItem.setEnabled(false);
        usernameItem.setFont(Theme.FONT_BOLD);
        JMenuItem detailItem = new JMenuItem("Tài khoản");
        detailItem.setEnabled(false);
        popup.add(usernameItem);
        popup.add(detailItem);
        popup.addSeparator();

        JMenuItem profileItem = new JMenuItem("Hồ sơ cá nhân");
        profileItem.addActionListener(e -> {
            if (requireVerifiedSession()) {
                new ProfileDialog((Frame) SwingUtilities.getWindowAncestor(this)).setVisible(true);
            }
        });
        popup.add(profileItem);

        JMenuItem changePasswordItem = new JMenuItem("Đổi mật khẩu");
        changePasswordItem.addActionListener(e -> {
            if (requireVerifiedSession()) {
                new ChangePasswordDialog(
                        (Frame) SwingUtilities.getWindowAncestor(this), authService).setVisible(true);
            }
        });
        popup.add(changePasswordItem);

        popup.addSeparator();

        JMenuItem logoutItem = new JMenuItem("Đăng xuất");
        logoutItem.addActionListener(e -> {
            if (onLogoutRequested != null) {
                onLogoutRequested.run();
            } else {
                JOptionPane.showMessageDialog(this,
                        "Đăng xuất chỉ khả dụng ở cửa sổ chính của ứng dụng.",
                        "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            }
        });
        popup.add(logoutItem);

        popup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                refreshProfileHeader(usernameItem, detailItem);
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
            }

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {
            }
        });
        return popup;
    }

    private void refreshProfileHeader(JMenuItem usernameItem, JMenuItem detailItem) {
        String username = SessionContext.currentUsername();
        usernameItem.setText(username == null || username.isBlank() ? "Chưa đăng nhập" : username);
        detailItem.setText("Đang tải thông tin...");
        try {
            AsyncUi.runAsync(profileService::getCurrentProfile,
                    maybeProfile -> detailItem.setText(maybeProfile
                            .map(profile -> profile.fullName() + " • " + profile.email())
                            .orElse("")),
                    error -> detailItem.setText(""));
        } catch (IllegalStateException e) {
            detailItem.setText("");
        }
    }

    private boolean requireVerifiedSession() {
        if (SessionContext.isOperational()) {
            return true;
        }
        JOptionPane.showMessageDialog(this,
                "Phiên đăng nhập đang chờ xác minh. Vui lòng thử lại sau.",
                "Phiên đăng nhập", JOptionPane.WARNING_MESSAGE);
        return false;
    }

    /** Burger icon drawn directly so it renders regardless of the UI font's glyph coverage. */
    private static Icon burgerMenuIcon() {
        int size = 16;
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.DARK_GRAY);
            graphics.setStroke(new BasicStroke(2f));
            for (int y = 4; y <= 12; y += 4) {
                graphics.drawLine(2, y, 13, y);
            }
        } finally {
            graphics.dispose();
        }
        return new ImageIcon(image);
    }

    /**
     * Reports the sender of the message whose popup was used. The sender
     * necessarily sent a message in this shared conversation, satisfying
     * the service evidence rule; no picker or header button is needed.
     */
    private void reportSpamForSender(int reportedUserId) {
        if (currentActiveContact == null || reportedUserId <= 0) {
            return;
        }
        try {
            boolean reported = friendService.reportSpam(reportedUserId);
            if (reported) {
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

    // ---------------------------------------------------------------- LLM (11.8)

    /**
     * Enables/disables the AI buttons from configuration, conversation and
     * verified encryption metadata (see {@link LlmService#isUsableForConversation}).
     * The gate is fail-closed: it opens only after the current conversation
     * was verified non-encrypted, regardless of how many messages it has.
     * {@code GroqLlmService} re-checks authoritatively before any HTTP call.
     */
    private void refreshLlmButtons() {
        if (suggestButton == null || rewriteButton == null) {
            return;
        }
        boolean configured = llmService.isConfigured();
        boolean hasConversation = currentActiveContact != null;
        boolean enabled = configured && hasConversation
                && currentConversationAiAllowed && !llmRequestInFlight;
        suggestButton.setEnabled(enabled && currentConversationMessageCount > 0);
        String draft = messageInputField == null ? "" : messageInputField.getText();
        rewriteButton.setEnabled(enabled && !draft.isBlank());

        String tooltip;
        if (!configured) {
            tooltip = "Chưa cấu hình biến môi trường GROQ_API_KEY";
        } else if (!hasConversation) {
            tooltip = "Chọn một hội thoại để dùng AI";
        } else if (!currentConversationAiAllowed) {
            tooltip = "AI không khả dụng trong nhóm mã hoá (E2EE) "
                    + "hoặc chưa xác minh được trạng thái mã hoá";
        } else if (llmRequestInFlight) {
            tooltip = "Đang chờ phản hồi từ Groq...";
        } else if (currentConversationMessageCount == 0) {
            tooltip = "Chưa có tin nhắn nào trong hội thoại để gợi ý (vẫn sửa được bản nháp)";
        } else {
            tooltip = "Nội dung được gửi tới dịch vụ Groq (bên thứ ba) khi sử dụng";
        }
        suggestButton.setToolTipText(tooltip);
        rewriteButton.setToolTipText(tooltip);
    }

    private boolean isCurrentLlmGeneration(int generation, int conversationId) {
        return generation == llmGeneration
                && currentActiveContact != null
                && currentActiveContact.conversationId() == conversationId;
    }

    private void handleSuggestReplies() {
        if (currentActiveContact == null || llmRequestInFlight) {
            return;
        }
        int conversationId = currentActiveContact.conversationId();
        String conversationName = currentActiveContact.name();
        int generation = llmGeneration;
        List<LlmService.ChatSnippet> snippets;
        try {
            snippets = chatService.getMessages(conversationId).stream()
                    .map(message -> new LlmService.ChatSnippet(
                            message.senderName(), message.content(), message.isMe()))
                    .toList();
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
            return;
        }
        llmRequestInFlight = true;
        refreshLlmButtons();
        AsyncUi.runAsync(() -> llmService.suggestReplies(conversationId, conversationName, snippets),
                suggestions -> {
            llmRequestInFlight = false;
            refreshLlmButtons();
            if (!isCurrentLlmGeneration(generation, conversationId)) {
                return; // user switched conversation meanwhile: drop the stale result
            }
            LlmSuggestionDialog dialog = new LlmSuggestionDialog(
                    (Frame) SwingUtilities.getWindowAncestor(this), suggestions);
            dialog.setVisible(true);
            String chosen = dialog.getSelectedSuggestion();
            if (chosen != null && isCurrentLlmGeneration(generation, conversationId)) {
                messageInputField.setText(chosen);
                messageInputField.requestFocusInWindow();
                refreshLlmButtons();
            }
        }, error -> {
            llmRequestInFlight = false;
            refreshLlmButtons();
            if (!isCurrentLlmGeneration(generation, conversationId)) {
                return;
            }
            showLlmError(error);
        });
    }

    private void handleRewriteDraft() {
        if (currentActiveContact == null || llmRequestInFlight) {
            return;
        }
        String snapshot = messageInputField.getText();
        if (snapshot.isBlank()) {
            JOptionPane.showMessageDialog(this,
                    "Hãy nhập bản nháp cần chỉnh sửa trước.",
                    "AI", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int conversationId = currentActiveContact.conversationId();
        int generation = llmGeneration;
        llmRequestInFlight = true;
        refreshLlmButtons();
        AsyncUi.runAsync(() -> llmService.rewriteDraft(conversationId, snapshot), revised -> {
            llmRequestInFlight = false;
            refreshLlmButtons();
            if (!isCurrentLlmGeneration(generation, conversationId)) {
                return; // user switched conversation meanwhile: drop the stale result
            }
            if (!messageInputField.getText().equals(snapshot)) {
                JOptionPane.showMessageDialog(this,
                        "Bản nháp đã thay đổi trong lúc chờ. Kết quả chỉnh sửa của bản cũ đã bị bỏ qua.",
                        "AI", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            LlmRewriteDialog dialog = new LlmRewriteDialog(
                    (Frame) SwingUtilities.getWindowAncestor(this), snapshot, revised);
            dialog.setVisible(true);
            if (dialog.isAccepted()
                    && isCurrentLlmGeneration(generation, conversationId)
                    && messageInputField.getText().equals(snapshot)) {
                messageInputField.setText(dialog.getRewrittenText());
                messageInputField.requestFocusInWindow();
                refreshLlmButtons();
            }
        }, error -> {
            llmRequestInFlight = false;
            refreshLlmButtons();
            if (!isCurrentLlmGeneration(generation, conversationId)) {
                return;
            }
            showLlmError(error);
        });
    }

    private void showLlmError(Throwable error) {
        String message;
        if (error instanceof LlmException llmException) {
            message = llmException.getMessage();
        } else if (error instanceof IllegalStateException) {
            message = "Phiên đăng nhập chưa được xác minh. Vui lòng đăng nhập lại.";
        } else {
            message = "Không gọi được dịch vụ AI. Vui lòng thử lại sau.";
        }
        JOptionPane.showMessageDialog(this, message, "AI", JOptionPane.ERROR_MESSAGE);
    }

    private void handleSendMessage() {
        String content = messageInputField.getText().trim();
        if (content.isEmpty() || currentActiveContact == null) {
            return;
        }

        boolean sent;
        try {
            sent = chatService.sendMessage(currentActiveContact.conversationId(), content);
        } catch (IllegalStateException e) {
            activeChatStatusLabel.setText("Chưa xác minh phiên đăng nhập");
            activeChatStatusLabel.setForeground(Theme.DANGER_COLOR);
            return;
        }
        if (!sent) {
            JOptionPane.showMessageDialog(this,
                    "Không gửi được tin nhắn. Nội dung vẫn được giữ trong ô nhập, vui lòng thử lại.",
                    "Gửi tin nhắn", JOptionPane.ERROR_MESSAGE);
            return;
        }
        messageInputField.setText("");

        // Reload the selected conversation's messages
        selectConversation(currentActiveContact);
    }
}
