package edu.hcmus.chat.user.ui.components;

import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;

/**
 * A single chat-message bubble component.
 * 100% plain Java Swing (JTextArea + JPanel) - absolutely no HTML/CSS tags.
 */
public class ChatBubblePanel extends JPanel {

    private static final Color SELECTED_BACKGROUND = new Color(255, 224, 130);
    private static final Color HIGHLIGHTED_BACKGROUND = new Color(198, 239, 206);

    private final long messageId;
    private final int senderId;
    private final boolean mine;
    private final JTextArea messageArea;
    private final JPanel bubbleContainer;
    private final Color originalBackground;
    private boolean selectable;
    private boolean selected;
    private boolean highlighted;
    private Consumer<Long> onSelectionToggle = id -> { };
    private Consumer<MouseEvent> onPopupRequest = event -> { };

    public ChatBubblePanel(String senderName, String messageContent, String time, boolean isMe) {
        this(0L, -1, senderName, messageContent, time, isMe);
    }

    public ChatBubblePanel(long messageId, String senderName, String messageContent, String time, boolean isMe) {
        this(messageId, -1, senderName, messageContent, time, isMe);
    }

    public ChatBubblePanel(long messageId, int senderId, String senderName, String messageContent,
                           String time, boolean isMe) {
        this.messageId = messageId;
        this.senderId = senderId;
        this.mine = isMe;
        setLayout(new BorderLayout());
        setOpaque(false);
        setBorder(new EmptyBorder(4, 10, 4, 10));

        // Container frame for the message content (the bubble)
        bubbleContainer = new JPanel();
        bubbleContainer.setLayout(new BoxLayout(bubbleContainer, BoxLayout.Y_AXIS));
        bubbleContainer.setOpaque(true);

        // 1. Sender name (for the other party's messages)
        if (!isMe && senderName != null && !senderName.isEmpty()) {
            JLabel nameLabel = new JLabel(senderName);
            nameLabel.setFont(Theme.FONT_SMALL);
            nameLabel.setForeground(Theme.PRIMARY_COLOR);
            nameLabel.setBorder(new EmptyBorder(0, 0, 2, 0));
            bubbleContainer.add(nameLabel);
        }

        // 2. Message text area (auto-wrapping JTextArea, 100% plain Java)
        messageArea = new JTextArea(messageContent);
        messageArea.setFont(Theme.FONT_REGULAR);
        messageArea.setEditable(false);
        messageArea.setFocusable(false);
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.setOpaque(false);
        // Cap the width so long messages do not stretch across the whole panel
        messageArea.setColumns(Math.min(30, Math.max(12, messageContent.length())));

        bubbleContainer.add(messageArea);

        // 3. Send time
        JLabel timeLabel = new JLabel(time);
        timeLabel.setFont(Theme.FONT_SMALL);
        timeLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);

        // Colours & rounded corners by sender
        if (isMe) {
            bubbleContainer.setBackground(Theme.PRIMARY_COLOR);
            messageArea.setForeground(Theme.PRIMARY_TEXT);
            timeLabel.setForeground(new Color(220, 235, 255));
            bubbleContainer.setBorder(new CompoundBorder(
                    new LineBorder(Theme.PRIMARY_HOVER, 1, true),
                    new EmptyBorder(8, 12, 6, 12)
            ));
        } else {
            bubbleContainer.setBackground(Theme.SECONDARY_COLOR);
            messageArea.setForeground(Theme.TEXT_DARK);
            timeLabel.setForeground(Theme.TEXT_MUTED);
            bubbleContainer.setBorder(new CompoundBorder(
                    new LineBorder(Theme.BORDER_COLOR, 1, true),
                    new EmptyBorder(8, 12, 6, 12)
            ));
        }

        bubbleContainer.add(Box.createVerticalStrut(2));
        bubbleContainer.add(timeLabel);
        originalBackground = bubbleContainer.getBackground();

        MouseAdapter bubbleMouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                handlePopupTrigger(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                handlePopupTrigger(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                handleBubbleClick(e);
            }
        };
        bubbleContainer.addMouseListener(bubbleMouse);
        messageArea.addMouseListener(bubbleMouse);

        // Left / right alignment
        JPanel alignmentPanel = new JPanel(new FlowLayout(isMe ? FlowLayout.RIGHT : FlowLayout.LEFT, 0, 0));
        alignmentPanel.setOpaque(false);
        alignmentPanel.add(bubbleContainer);

        add(alignmentPanel, BorderLayout.CENTER);
    }

    public long getMessageId() {
        return messageId;
    }

    public int getSenderId() {
        return senderId;
    }

    public boolean isMine() {
        return mine;
    }

    public void setOnPopupRequest(Consumer<MouseEvent> onPopupRequest) {
        this.onPopupRequest = onPopupRequest == null ? event -> { } : onPopupRequest;
    }

    /** Right-click (popup trigger) asks the owner to show the message popup menu. */
    void handlePopupTrigger(MouseEvent e) {
        if (e.isPopupTrigger()) {
            onPopupRequest.accept(e);
        }
    }

    /** Left click toggles multi-selection in selection mode; otherwise it asks for the popup. */
    void handleBubbleClick(MouseEvent e) {
        if (selectable) {
            selected = !selected;
            refreshBackground();
            onSelectionToggle.accept(messageId);
        } else if (e.getButton() == MouseEvent.BUTTON1) {
            onPopupRequest.accept(e);
        }
    }

    public void setSelectable(boolean selectable, Consumer<Long> onToggle) {
        this.selectable = selectable;
        String hint = selectable
                ? "Bấm để chọn/bỏ chọn tin nhắn này"
                : "Bấm để mở thao tác với tin nhắn (xóa, báo cáo...)";
        bubbleContainer.setToolTipText(hint);
        messageArea.setToolTipText(hint);
        if (onToggle != null) {
            this.onSelectionToggle = onToggle;
        }
        if (!selectable) {
            selected = false;
            refreshBackground();
        }
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelectedVisual(boolean selected) {
        this.selected = selected;
        refreshBackground();
    }

    public void setHighlighted(boolean highlighted) {
        this.highlighted = highlighted;
        refreshBackground();
    }

    private void refreshBackground() {
        if (selected) {
            bubbleContainer.setBackground(SELECTED_BACKGROUND);
        } else if (highlighted) {
            bubbleContainer.setBackground(HIGHLIGHTED_BACKGROUND);
        } else {
            bubbleContainer.setBackground(originalBackground);
        }
    }
}
