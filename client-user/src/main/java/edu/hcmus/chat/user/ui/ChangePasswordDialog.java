package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserServiceFactory;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.validation.PasswordPolicy;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Password-change dialog for the signed-in user.
 *
 * <p>Keeps the current session and closes the others (done by the service in one
 * transaction). The new password must be retyped to avoid typos. Runs in the background,
 * so the EDT never blocks.</p>
 */
public class ChangePasswordDialog extends JDialog {

    private static final Logger LOGGER = Logger.getLogger(ChangePasswordDialog.class.getName());

    private final AuthService authService;

    private final JPasswordField oldPasswordField = new JPasswordField();
    private final JPasswordField newPasswordField = new JPasswordField();
    private final JPasswordField confirmPasswordField = new JPasswordField();
    private final JLabel statusLabel = new JLabel(" ");
    private final JButton saveButton = Theme.createPrimaryButton("Đổi mật khẩu");
    private final JButton cancelButton = Theme.createSecondaryButton("Huỷ");

    private boolean busy;

    public ChangePasswordDialog(Window owner) {
        this(owner, UserServiceFactory.getAuthService());
    }

    public ChangePasswordDialog(Window owner, AuthService authService) {
        super(owner, "Đổi mật khẩu", ModalityType.APPLICATION_MODAL);
        this.authService = authService;
        initUI();
    }

    private void initUI() {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        JPanel root = new JPanel(new BorderLayout(0, 16));
        root.setBackground(Theme.BG_SURFACE);
        root.setBorder(new EmptyBorder(20, 28, 20, 28));

        JLabel title = new JLabel("ĐỔI MẬT KHẨU");
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.PRIMARY_COLOR);
        root.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(4, 0, 4, 12);
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = GridBagConstraints.HORIZONTAL;

        addRow(form, constraints, 0, "Mật khẩu hiện tại", oldPasswordField);
        addRow(form, constraints, 1, "Mật khẩu mới (ít nhất 8 ký tự)", newPasswordField);
        addRow(form, constraints, 2, "Nhập lại mật khẩu mới", confirmPasswordField);
        root.add(form, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(0, 10));
        footer.setOpaque(false);
        statusLabel.setFont(Theme.FONT_SMALL);
        statusLabel.setForeground(Theme.TEXT_MUTED);
        footer.add(statusLabel, BorderLayout.NORTH);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        saveButton.addActionListener(e -> submit());
        cancelButton.addActionListener(e -> dispose());
        buttons.add(cancelButton);
        buttons.add(saveButton);
        footer.add(buttons, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);

        setContentPane(root);
        setSize(460, 300);
        setLocationRelativeTo(getOwner());
    }

    private void addRow(JPanel form, GridBagConstraints constraints, int row,
                        String label, JComponent field) {
        constraints.gridy = row;
        constraints.gridx = 0;
        constraints.weightx = 0;
        JLabel caption = new JLabel(label);
        caption.setFont(Theme.FONT_REGULAR);
        caption.setForeground(Theme.TEXT_MUTED);
        form.add(caption, constraints);

        constraints.gridx = 1;
        constraints.weightx = 1;
        form.add(field, constraints);
    }

    private void submit() {
        if (busy) {
            return;
        }
        if (!SessionContext.isOperational()) {
            setStatus("Phiên đăng nhập chưa được xác minh. Vui lòng thử lại sau.", Theme.DANGER_COLOR);
            return;
        }
        String username = SessionContext.currentUsername();
        if (username == null) {
            setStatus("Không xác định được người dùng hiện tại.", Theme.DANGER_COLOR);
            return;
        }

        String oldPassword = new String(oldPasswordField.getPassword());
        String newPassword = new String(newPasswordField.getPassword());
        String confirmPassword = new String(confirmPasswordField.getPassword());

        if (oldPassword.isEmpty()) {
            setStatus("Vui lòng nhập mật khẩu hiện tại.", Theme.DANGER_COLOR);
            return;
        }
        // Check with the shared Service policy: minimum counted in Unicode code points,
        // and reject anything over BCrypt's 72 UTF-8 bytes before
        // calling the Service. Passwords are never trimmed or truncated.
        if (PasswordPolicy.exceedsMaxBcryptBytes(newPassword)) {
            setStatus("Mật khẩu mới quá dài. Vui lòng nhập mật khẩu tối đa 72 bytes.", Theme.DANGER_COLOR);
            return;
        }
        if (!PasswordPolicy.isValid(newPassword)) {
            setStatus("Mật khẩu mới phải có ít nhất 8 ký tự.", Theme.DANGER_COLOR);
            return;
        }
        if (!newPassword.equals(confirmPassword)) {
            setStatus("Mật khẩu mới và phần nhập lại không khớp.", Theme.DANGER_COLOR);
            return;
        }

        setBusy(true);
        AsyncUi.runAsync(
                () -> authService.changePassword(username, oldPassword, newPassword),
                success -> {
                    setBusy(false);
                    if (success) {
                        if (UserServiceFactory.getChatService() instanceof SocketChatService socketChatService) {
                            socketChatService.setConnectionPassword(newPassword.toCharArray());
                        }
                        dispose();
                        JOptionPane.showMessageDialog(getOwner(),
                                "Đổi mật khẩu thành công. Các phiên đăng nhập khác đã bị đóng.",
                                "Thành công", JOptionPane.INFORMATION_MESSAGE);
                    } else {
                        setStatus("Mật khẩu hiện tại không đúng hoặc mật khẩu mới không hợp lệ.",
                                Theme.DANGER_COLOR);
                    }
                },
                error -> {
                    LOGGER.log(Level.WARNING, "Lỗi khi đổi mật khẩu", error);
                    setBusy(false);
                    setStatus("Không đổi được mật khẩu do lỗi hệ thống. Vui lòng thử lại.",
                            Theme.DANGER_COLOR);
                });
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        oldPasswordField.setEnabled(!busy);
        newPasswordField.setEnabled(!busy);
        confirmPasswordField.setEnabled(!busy);
        saveButton.setEnabled(!busy);
        cancelButton.setEnabled(!busy);
    }

    private void setStatus(String message, Color color) {
        statusLabel.setText(message == null || message.isBlank() ? " " : message);
        statusLabel.setForeground(color);
    }
}
