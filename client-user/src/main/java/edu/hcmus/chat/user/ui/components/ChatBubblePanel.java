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
 * Thành phần hiển thị một bong bóng tin nhắn (Chat Bubble).
 * THUẦN 100% JAVA SWING (JTextArea + JPanel) - TUYỆT ĐỐI KHÔNG DÙNG THẺ HTML/CSS.
 */
public class ChatBubblePanel extends JPanel {

    private static final Color SELECTED_BACKGROUND = new Color(255, 224, 130);
    private static final Color HIGHLIGHTED_BACKGROUND = new Color(198, 239, 206);

    private final long messageId;
    private final JPanel bubbleContainer;
    private final Color originalBackground;
    private boolean selectable;
    private boolean selected;
    private boolean highlighted;
    private Consumer<Long> onSelectionToggle = id -> { };

    public ChatBubblePanel(String senderName, String messageContent, String time, boolean isMe) {
        this(0L, senderName, messageContent, time, isMe);
    }

    public ChatBubblePanel(long messageId, String senderName, String messageContent, String time, boolean isMe) {
        this.messageId = messageId;
        setLayout(new BorderLayout());
        setOpaque(false);
        setBorder(new EmptyBorder(4, 10, 4, 10));

        // Khung chứa nội dung tin nhắn (Bong bóng)
        bubbleContainer = new JPanel();
        bubbleContainer.setLayout(new BoxLayout(bubbleContainer, BoxLayout.Y_AXIS));
        bubbleContainer.setOpaque(true);

        // 1. Tên người gửi (nếu là tin nhắn của đối phương)
        if (!isMe && senderName != null && !senderName.isEmpty()) {
            JLabel nameLabel = new JLabel(senderName);
            nameLabel.setFont(Theme.FONT_SMALL);
            nameLabel.setForeground(Theme.PRIMARY_COLOR);
            nameLabel.setBorder(new EmptyBorder(0, 0, 2, 0));
            bubbleContainer.add(nameLabel);
        }

        // 2. Ô văn bản tin nhắn (Dùng JTextArea tự động ngắt dòng, 100% Java thuần)
        JTextArea messageArea = new JTextArea(messageContent);
        messageArea.setFont(Theme.FONT_REGULAR);
        messageArea.setEditable(false);
        messageArea.setFocusable(false);
        messageArea.setLineWrap(true);
        messageArea.setWrapStyleWord(true);
        messageArea.setOpaque(false);
        // Giới hạn chiều rộng tối đa để tin nhắn không bị kéo dài hết bề ngang màn hình
        messageArea.setColumns(Math.min(30, Math.max(12, messageContent.length())));

        bubbleContainer.add(messageArea);

        // 3. Thời gian gửi
        JLabel timeLabel = new JLabel(time);
        timeLabel.setFont(Theme.FONT_SMALL);
        timeLabel.setAlignmentX(Component.RIGHT_ALIGNMENT);

        // Phối màu & Bo góc theo người gửi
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

        MouseAdapter toggleOnClick = new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (selectable) {
                    selected = !selected;
                    refreshBackground();
                    onSelectionToggle.accept(messageId);
                }
            }
        };
        bubbleContainer.addMouseListener(toggleOnClick);
        messageArea.addMouseListener(toggleOnClick);

        // Căn chỉnh vị trí Trái / Phải
        JPanel alignmentPanel = new JPanel(new FlowLayout(isMe ? FlowLayout.RIGHT : FlowLayout.LEFT, 0, 0));
        alignmentPanel.setOpaque(false);
        alignmentPanel.add(bubbleContainer);

        add(alignmentPanel, BorderLayout.CENTER);
    }

    public long getMessageId() {
        return messageId;
    }

    public void setSelectable(boolean selectable, Consumer<Long> onToggle) {
        this.selectable = selectable;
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
