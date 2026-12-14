package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.List;

/**
 * Lets the user pick one of the LLM reply suggestions. Picking a suggestion
 * only fills the chat input; nothing is ever sent automatically.
 */
public final class LlmSuggestionDialog extends JDialog {

    private final JList<String> suggestionList;
    private String selectedSuggestion;

    public LlmSuggestionDialog(Window owner, List<String> suggestions) {
        super(owner, "Gợi ý trả lời bằng AI", ModalityType.APPLICATION_MODAL);
        setSize(480, 300);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(0, 10));
        setBackground(Theme.BG_SURFACE);
        ((JPanel) getContentPane()).setBorder(new EmptyBorder(16, 16, 16, 16));

        add(Theme.createHeaderLabel("Chọn một gợi ý"), BorderLayout.NORTH);

        suggestionList = new JList<>(suggestions.toArray(String[]::new));
        suggestionList.setFont(Theme.FONT_REGULAR);
        suggestionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        if (!suggestions.isEmpty()) {
            suggestionList.setSelectedIndex(0);
        }
        suggestionList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    applySelected();
                }
            }
        });
        add(new JScrollPane(suggestionList), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 8));
        bottom.setOpaque(false);
        JLabel note = new JLabel("<html>Các gợi ý do Groq tạo từ tối đa 10 tin gần nhất của "
                + "hội thoại này. Nội dung được gửi tới dịch vụ bên thứ ba (Groq) khi bạn bấm nút "
                + "gợi ý. Chọn một gợi ý chỉ điền vào ô nhập tin nhắn, không tự gửi.</html>");
        note.setFont(Theme.FONT_REGULAR);
        note.setForeground(Theme.TEXT_MUTED);
        bottom.add(note, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton btnUse = Theme.createPrimaryButton("Dùng gợi ý đã chọn");
        btnUse.addActionListener(e -> applySelected());
        JButton btnClose = Theme.createSecondaryButton("Đóng");
        btnClose.addActionListener(e -> dispose());
        buttons.add(btnUse);
        buttons.add(btnClose);
        bottom.add(buttons, BorderLayout.SOUTH);

        add(bottom, BorderLayout.SOUTH);
    }

    private void applySelected() {
        String value = suggestionList.getSelectedValue();
        if (value != null) {
            selectedSuggestion = value;
            dispose();
        }
    }

    /** Test seam: select and apply the suggestion at the given index. */
    void applySuggestionAt(int index) {
        suggestionList.setSelectedIndex(index);
        applySelected();
    }

    public String getSelectedSuggestion() {
        return selectedSuggestion;
    }
}
