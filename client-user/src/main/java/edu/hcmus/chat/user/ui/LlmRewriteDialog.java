package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/**
 * Shows the original draft next to the LLM rewrite. The rewritten text is
 * applied (by the owning panel) only when the user explicitly accepts here.
 */
public final class LlmRewriteDialog extends JDialog {

    private final String rewrittenText;
    private boolean accepted;

    public LlmRewriteDialog(Window owner, String originalDraft, String rewrittenText) {
        super(owner, "Chỉnh sửa bằng AI", ModalityType.APPLICATION_MODAL);
        this.rewrittenText = rewrittenText;
        setSize(520, 360);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(0, 10));
        setBackground(Theme.BG_SURFACE);
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(16, 16, 16, 16));

        JPanel center = new JPanel(new GridLayout(2, 1, 0, 10));
        center.setOpaque(false);
        center.add(textBlock("Bản nháp của bạn", originalDraft));
        center.add(textBlock("Bản đã chỉnh sửa", rewrittenText));
        add(center, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        bottom.setOpaque(false);
        JLabel note = new JLabel("<html>Bản đã chỉnh sửa do Groq tạo chỉ từ bản nháp ở trên "
                + "và được gửi tới dịch vụ bên thứ ba (Groq) khi bạn bấm nút sửa.</html>");
        note.setFont(Theme.FONT_REGULAR);
        note.setForeground(Theme.TEXT_MUTED);
        bottom.add(note, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton btnUse = Theme.createPrimaryButton("Dùng bản đã sửa");
        btnUse.addActionListener(e -> {
            accepted = true;
            dispose();
        });
        JButton btnKeep = Theme.createSecondaryButton("Giữ nguyên bản nháp");
        btnKeep.addActionListener(e -> {
            accepted = false;
            dispose();
        });
        buttons.add(btnUse);
        buttons.add(btnKeep);
        bottom.add(buttons, BorderLayout.SOUTH);

        add(bottom, BorderLayout.SOUTH);
    }

    private static JPanel textBlock(String title, String text) {
        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setOpaque(false);
        JLabel label = new JLabel(title);
        label.setFont(Theme.FONT_BOLD);
        JTextArea area = new JTextArea(text);
        area.setFont(Theme.FONT_REGULAR);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        panel.add(label, BorderLayout.NORTH);
        panel.add(new JScrollPane(area), BorderLayout.CENTER);
        return panel;
    }

    public boolean isAccepted() {
        return accepted;
    }

    public String getRewrittenText() {
        return rewrittenText;
    }
}
