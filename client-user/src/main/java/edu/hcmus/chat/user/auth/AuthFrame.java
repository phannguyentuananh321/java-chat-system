package edu.hcmus.chat.user.auth;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserServiceFactory;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.ui.AsyncUi;
import edu.hcmus.chat.user.validation.InputValidator;
import edu.hcmus.chat.user.validation.PasswordPolicy;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Authentication window (Login / Register / Forgot password) for the User subsystem.
 * Uses CardLayout to switch smoothly between forms in a single window.
 * 100% plain Java Swing.
 */
public class AuthFrame extends JFrame {

    private static final Logger LOGGER = Logger.getLogger(AuthFrame.class.getName());

    public static final String CARD_LOGIN = "CARD_LOGIN";
    public static final String CARD_REGISTER = "CARD_REGISTER";
    public static final String CARD_FORGOT = "CARD_FORGOT";

    private final CardLayout cardLayout = new CardLayout();
    private final JPanel rootPanel = new JPanel(cardLayout);

    private final AuthService authService;
    /** EDT-only access (handlers and AsyncUi callbacks all run on the EDT). */
    private final Set<JButton> inFlightButtons = new HashSet<>();
    /** Currently visible card, updated only on the EDT via {@link #showCard(String)}. */
    private String currentCard = CARD_LOGIN;
    /** Message produced after the user left the origin card, shown when they return. EDT-only. */
    private final Map<String, PendingMessage> pendingMessages = new HashMap<>();
    private boolean disposed;
    private boolean loginSuccessHandled;
    private Runnable onLoginSuccessCallback;

    private record PendingMessage(String message, String title, int messageType) {
    }

    public AuthFrame() {
        this(UserServiceFactory.getAuthService());
    }

    AuthFrame(AuthService authService) {
        this.authService = Objects.requireNonNull(authService, "authService");
        initUI();
    }

    public void setOnLoginSuccess(Runnable callback) {
        this.onLoginSuccessCallback = callback;
    }

    /**
     * Shows a message to the user. This seam lets tests replace the real dialog
     * with an in-memory recording (a modal dialog would block the EDT during tests).
     */
    protected void showMessage(String message, String title, int messageType) {
        JOptionPane.showMessageDialog(this, message, title, messageType);
    }

    @Override
    public void dispose() {
        disposed = true;
        super.dispose();
    }

    /**
     * Switches the card and records the current card. If a pending message exists for
     * the destination card (a late result from an earlier operation), shows it exactly once
     * right after switching. Never touches Swing after the frame is disposed.
     */
    private void showCard(String card) {
        if (disposed) {
            return;
        }
        currentCard = card;
        cardLayout.show(rootPanel, card);
        PendingMessage pending = pendingMessages.remove(card);
        if (pending != null) {
            showMessage(pending.message(), pending.title(), pending.messageType());
        }
    }

    /**
     * Shows an operation result in the right context: still on the origin card,
     * show it now; on another card, store it as pending to show
     * when the user returns to the origin card, instead of overlaying an old card's dialog
     * on what the user is doing. Never touches the UI after disposal.
     */
    private void showResultMessage(String originCard, String message, String title, int messageType) {
        if (disposed) {
            return;
        }
        if (originCard.equals(currentCard)) {
            showMessage(message, title, messageType);
        } else {
            pendingMessages.put(originCard, new PendingMessage(message, title, messageType));
        }
    }

    /**
     * Revokes exactly the session just created by login, using the sessionId captured
     * right when {@code login()} returns (never re-reads SessionContext at
     * late-callback time, since the current session may have changed). Revocation
     * runs in the background and only calls the service; the service-side `logout(sessionId)` also only
     * clears the local session if that session is still the current one.
     */
    private void revokeLoginSession(long createdSessionId) {
        try {
            AsyncUi.runAsync(() -> authService.logout(createdSessionId),
                    ignored -> { },
                    error -> LOGGER.log(Level.WARNING,
                            "Không thu hồi được phiên vừa tạo sau đăng nhập: " + createdSessionId, error));
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING,
                    "Không khởi chạy được thu hồi phiên vừa tạo: " + createdSessionId, e);
            try {
                authService.logout(createdSessionId);
            } catch (RuntimeException logoutError) {
                LOGGER.log(Level.WARNING,
                        "Không thu hồi được phiên vừa tạo sau đăng nhập: " + createdSessionId, logoutError);
            }
        }
    }

    /**
     * Completes a successful login exactly once.
     *
     * <p>If the frame is alive: open the main window via callback and dispose AuthFrame,
     * even if the user switched cards (the stale-callback exception because
     * a session was created). If opening the main window fails, revokes
     * the just-created session by ID, shows a generic system error (not a wrong-password
     * error), and keeps AuthFrame alive for a retry. If the frame was
     * disposed before the callback: never touches the UI, only revokes exactly the
     * just-created session to avoid an orphaned session.</p>
     */
    private void handleLoginSuccess(long createdSessionId) {
        if (loginSuccessHandled) {
            return;
        }
        if (disposed) {
            loginSuccessHandled = true;
            revokeLoginSession(createdSessionId);
            return;
        }
        loginSuccessHandled = true;
        try {
            if (onLoginSuccessCallback != null) {
                onLoginSuccessCallback.run();
            }
        } catch (RuntimeException callbackError) {
            // Opening the main window failed after the service created a session: revoke
            // exactly that session instead of only logging and disposing AuthFrame. Reset
            // the handled flag so a later retry can still open the main window.
            loginSuccessHandled = false;
            LOGGER.log(Level.WARNING,
                    "Không mở được cửa sổ chính sau đăng nhập thành công; thu hồi phiên vừa tạo", callbackError);
            revokeLoginSession(createdSessionId);
            showResultMessage(CARD_LOGIN,
                    "Không thể đăng nhập lúc này. Vui lòng thử lại sau.", "Lỗi", JOptionPane.ERROR_MESSAGE);
            return;
        }
        dispose();
    }

    /**
     * Runs an authentication operation on a background thread via {@link AsyncUi}.
     *
     * <p>Must be called on the EDT: all form data is read before calling,
     * {@code work} only calls the service and never touches Swing, while {@code onResult}
     * runs on the EDT inside the callback, so it may update the UI. The submit button
     * stays disabled (labelled as processing) throughout,
     * duplicate submits are rejected, and the button is always restored on result, error,
     * or launch failure.</p>
     *
     * <p>A {@code false} result is a business error shown by the handler itself;
     * background exceptions go through AsyncUi's {@code onFailure}
     * (already unwrapped to the root cause, interrupt flag restored) and are reported
     * through the generic {@code systemErrorMessage} — never exposing stack traces or
     * internal details to the user.</p>
     */
    private void runAuthTask(String originCard, JButton submitButton, List<JButton> lockedButtons,
                             Supplier<Boolean> work, Consumer<Boolean> onResult,
                             String systemErrorMessage) {
        Objects.requireNonNull(originCard, "originCard");
        Objects.requireNonNull(submitButton, "submitButton");
        Objects.requireNonNull(lockedButtons, "lockedButtons");
        Objects.requireNonNull(work, "work");
        Objects.requireNonNull(onResult, "onResult");
        Objects.requireNonNull(systemErrorMessage, "systemErrorMessage");

        // One authentication operation at a time across the whole AuthFrame: same-group
        // exclusion partners (e.g. the Send-code / Reset-password pair) are rejected silently
        // because their buttons are disabled; operations from another group also cannot start
        // but the user gets a clear message instead of silence.
        // Card navigation is unaffected by this policy.
        if (lockedButtons.stream().anyMatch(inFlightButtons::contains)) {
            return;
        }
        if (!inFlightButtons.isEmpty()) {
            showResultMessage(originCard,
                    "Đang xử lý yêu cầu trước đó. Vui lòng chờ hoàn thành.",
                    "Thông báo", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        String originalText = submitButton.getText();
        inFlightButtons.add(submitButton);
        for (JButton lockedButton : lockedButtons) {
            lockedButton.setEnabled(false);
        }
        submitButton.setText("Đang xử lý...");

        try {
            AsyncUi.runAsync(work,
                    result -> {
                        try {
                            onResult.accept(result);
                        } catch (RuntimeException callbackError) {
                            // A UI update failure after the service already succeeded
                            // is logged separately; it must not become a system error
                            // or a business failure, and must not propagate onto the EDT.
                            LOGGER.log(Level.WARNING,
                                    "Lỗi khi cập nhật giao diện sau thao tác xác thực", callbackError);
                        } finally {
                            finishAuthTask(submitButton, originalText, lockedButtons);
                        }
                    },
                    error -> {
                        LOGGER.log(Level.WARNING, "Lỗi hệ thống khi xử lý thao tác xác thực", error);
                        try {
                            showResultMessage(originCard, systemErrorMessage, "Lỗi", JOptionPane.ERROR_MESSAGE);
                        } catch (RuntimeException callbackError) {
                            LOGGER.log(Level.WARNING,
                                    "Lỗi khi hiển thị thông báo lỗi hệ thống", callbackError);
                        } finally {
                            finishAuthTask(submitButton, originalText, lockedButtons);
                        }
                    });
        } catch (RuntimeException e) {
            // A synchronous launch failure (e.g. not on the EDT) must still
            // restore the UI instead of leaving the button disabled forever.
            LOGGER.log(Level.WARNING, "Không khởi chạy được thao tác xác thực", e);
            try {
                showResultMessage(originCard, systemErrorMessage, "Lỗi", JOptionPane.ERROR_MESSAGE);
            } finally {
                finishAuthTask(submitButton, originalText, lockedButtons);
            }
        }
    }

    private void finishAuthTask(JButton submitButton, String originalText, List<JButton> lockedButtons) {
        inFlightButtons.remove(submitButton);
        if (disposed) {
            // Never access Swing components after the frame is closed.
            return;
        }
        submitButton.setText(originalText);
        for (JButton lockedButton : lockedButtons) {
            lockedButton.setEnabled(true);
        }
    }

    private void initUI() {
        setTitle("Hệ thống Chat HCMUS - Xác thực tài khoản");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(480, 640);
        setLocationRelativeTo(null);
        setResizable(false);

        rootPanel.add(createLoginPanel(), CARD_LOGIN);
        rootPanel.add(createRegisterPanel(), CARD_REGISTER);
        rootPanel.add(createForgotPanel(), CARD_FORGOT);

        setContentPane(rootPanel);
        showCard(CARD_LOGIN);
    }

    // =========================================================================
    // 1. LOGIN FORM
    // =========================================================================
    private JPanel createLoginPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 20));
        panel.setBackground(Theme.BG_SURFACE);
        panel.setBorder(new EmptyBorder(30, 40, 30, 40));

        // Header
        JPanel header = new JPanel(new GridLayout(2, 1, 0, 6));
        header.setOpaque(false);
        JLabel title = new JLabel("ĐĂNG NHẬP", SwingConstants.CENTER);
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.PRIMARY_COLOR);

        JLabel subtitle = new JLabel("Chào mừng bạn quay trở lại hệ thống chat", SwingConstants.CENTER);
        subtitle.setFont(Theme.FONT_REGULAR);
        subtitle.setForeground(Theme.TEXT_MUTED);

        header.add(title);
        header.add(subtitle);
        panel.add(header, BorderLayout.NORTH);

        // Form fields
        JPanel form = new JPanel(new GridLayout(5, 1, 0, 10));
        form.setOpaque(false);

        JTextField usernameField = new JTextField();
        usernameField.setFont(Theme.FONT_REGULAR);
        usernameField.putClientProperty("JTextField.placeholderText", "Tên đăng nhập");

        JPasswordField passwordField = new JPasswordField();
        passwordField.setFont(Theme.FONT_REGULAR);
        passwordField.putClientProperty("JTextField.placeholderText", "Mật khẩu");

        JButton loginButton = Theme.createPrimaryButton("Đăng nhập");
        loginButton.addActionListener(e -> {
            String username = usernameField.getText();
            String password = new String(passwordField.getPassword());
            if (InputValidator.isBlank(username) || password.isEmpty()) {
                showResultMessage(CARD_LOGIN, "Vui lòng nhập tên đăng nhập và mật khẩu.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            AtomicLong createdSessionId = new AtomicLong(0);
            runAuthTask(CARD_LOGIN, loginButton, List.of(loginButton),
                    () -> {
                        boolean success = authService.login(username, password);
                        if (success) {
                            // Capture immediately when login returns, before any later
                            // SessionContext change; cleanup will revoke
                            // exactly this ID instead of relying on the current
                            // state when a late callback runs.
                            createdSessionId.set(SessionContext.currentSessionId());
                        }
                        return success;
                    },
                    success -> {
                        if (!success) {
                            showResultMessage(CARD_LOGIN,
                                    "Tên đăng nhập hoặc mật khẩu không hợp lệ!", "Lỗi", JOptionPane.ERROR_MESSAGE);
                            return;
                        }
                        // Provide this login's password so the socket connection
                        // can be authenticated server-side; cleared on logout.
                        if (UserServiceFactory.getChatService() instanceof SocketChatService socketChatService) {
                            socketChatService.setConnectionPassword(password.toCharArray());
                        }
                        handleLoginSuccess(createdSessionId.get());
                    },
                    "Không thể đăng nhập lúc này. Vui lòng thử lại sau.");
        });

        JButton btnGoForgot = new JButton("Quên mật khẩu?");
        btnGoForgot.setBorderPainted(false);
        btnGoForgot.setContentAreaFilled(false);
        btnGoForgot.setForeground(Theme.PRIMARY_COLOR);
        btnGoForgot.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnGoForgot.addActionListener(e -> showCard(CARD_FORGOT));

        JButton btnGoRegister = new JButton("Chưa có tài khoản? Đăng ký ngay");
        btnGoRegister.setBorderPainted(false);
        btnGoRegister.setContentAreaFilled(false);
        btnGoRegister.setForeground(Theme.TEXT_MUTED);
        btnGoRegister.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnGoRegister.addActionListener(e -> showCard(CARD_REGISTER));

        form.add(usernameField);
        form.add(passwordField);
        form.add(loginButton);
        form.add(btnGoForgot);
        form.add(btnGoRegister);

        panel.add(form, BorderLayout.CENTER);
        return panel;
    }

    // =========================================================================
    // 2. REGISTER FORM
    // =========================================================================
    private JPanel createRegisterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 15));
        panel.setBackground(Theme.BG_SURFACE);
        panel.setBorder(new EmptyBorder(25, 40, 25, 40));

        JLabel title = new JLabel("ĐĂNG KÝ TÀI KHOẢN", SwingConstants.CENTER);
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.PRIMARY_COLOR);
        panel.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridLayout(10, 1, 0, 8));
        form.setOpaque(false);

        JTextField usernameField = new JTextField();
        usernameField.putClientProperty("JTextField.placeholderText", "Tên đăng nhập (chữ cái, số)");

        JTextField fullNameField = new JTextField();
        fullNameField.putClientProperty("JTextField.placeholderText", "Họ và tên");

        JTextField emailField = new JTextField();
        emailField.putClientProperty("JTextField.placeholderText", "Email sinh viên (nhận mã / mật khẩu)");

        JPasswordField passwordField = new JPasswordField();
        passwordField.putClientProperty("JTextField.placeholderText", "Mật khẩu");

        JPasswordField confirmPasswordField = new JPasswordField();
        confirmPasswordField.putClientProperty("JTextField.placeholderText", "Nhập lại mật khẩu");

        JTextField addressField = new JTextField();
        addressField.putClientProperty("JTextField.placeholderText", "Địa chỉ");

        JComboBox<GenderType> genderCombo = new JComboBox<>(GenderType.values());

        JTextField dateOfBirthField = new JTextField();
        dateOfBirthField.putClientProperty("JTextField.placeholderText", "Ngày sinh (yyyy-MM-dd, có thể bỏ trống)");

        JButton registerButton = Theme.createPrimaryButton("Tạo tài khoản");
        registerButton.addActionListener(e -> {
            LocalDate dateOfBirth = null;
            String dateOfBirthText = dateOfBirthField.getText() == null ? "" : dateOfBirthField.getText().trim();
            if (!dateOfBirthText.isEmpty()) {
                try {
                    dateOfBirth = LocalDate.parse(dateOfBirthText);
                } catch (DateTimeParseException ex) {
                    showMessage("Ngày sinh không hợp lệ. Định dạng đúng là yyyy-MM-dd.",
                            "Lỗi", JOptionPane.ERROR_MESSAGE);
                    return;
                }
            }

            String username = usernameField.getText();
            String password = new String(passwordField.getPassword());
            String confirmPassword = new String(confirmPasswordField.getPassword());
            String fullName = fullNameField.getText();
            String email = emailField.getText();
            String address = addressField.getText();
            GenderType gender = (GenderType) genderCombo.getSelectedItem();
            LocalDate dateOfBirthValue = dateOfBirth;

            // Validate early on the EDT with the same rules as the Service; passwords
            // are not trimmed, and the confirmation password is only compared here,
            // never sent to the Service. Errors never discard form data.
            if (!InputValidator.isValidUsername(username)) {
                showResultMessage(CARD_REGISTER,
                        "Tên đăng nhập không hợp lệ. Chỉ gồm chữ cái, số và dấu gạch dưới, dài từ 3 đến 30 ký tự.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!InputValidator.isValidEmail(email)) {
                showResultMessage(CARD_REGISTER, "Email không hợp lệ.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (InputValidator.isBlank(fullName)) {
                showResultMessage(CARD_REGISTER, "Vui lòng nhập họ và tên.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (PasswordPolicy.exceedsMaxBcryptBytes(password)) {
                showResultMessage(CARD_REGISTER, "Mật khẩu quá dài. Vui lòng nhập mật khẩu tối đa 72 bytes.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!PasswordPolicy.isValid(password)) {
                showResultMessage(CARD_REGISTER, "Mật khẩu phải có ít nhất 8 ký tự.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!password.equals(confirmPassword)) {
                showResultMessage(CARD_REGISTER, "Mật khẩu nhập lại không khớp.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }

            runAuthTask(CARD_REGISTER, registerButton, List.of(registerButton),
                    () -> authService.register(username, password, fullName, email, address,
                            dateOfBirthValue, gender),
                    ok -> {
                        if (ok) {
                            showResultMessage(CARD_REGISTER,
                                    "Đăng ký thành công! Vui lòng đăng nhập.", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                            // Auto-navigate only while the user is still on the Register card;
                            // a late callback must not pull them away from the current card.
                            if (!disposed && CARD_REGISTER.equals(currentCard)) {
                                showCard(CARD_LOGIN);
                            }
                        } else {
                            showResultMessage(CARD_REGISTER,
                                    "Không thể đăng ký. Tên đăng nhập hoặc email có thể đã được sử dụng.",
                                    "Lỗi", JOptionPane.ERROR_MESSAGE);
                        }
                    },
                    "Không thể đăng ký lúc này. Vui lòng thử lại sau.");
        });

        JButton btnBackLogin = new JButton("Đã có tài khoản? Quay lại Đăng nhập");
        btnBackLogin.setBorderPainted(false);
        btnBackLogin.setContentAreaFilled(false);
        btnBackLogin.setForeground(Theme.PRIMARY_COLOR);
        btnBackLogin.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnBackLogin.addActionListener(e -> showCard(CARD_LOGIN));

        form.add(usernameField);
        form.add(fullNameField);
        form.add(emailField);
        form.add(passwordField);
        form.add(confirmPasswordField);
        form.add(addressField);
        form.add(genderCombo);
        form.add(dateOfBirthField);
        form.add(registerButton);
        form.add(btnBackLogin);

        panel.add(form, BorderLayout.CENTER);
        return panel;
    }

    // =========================================================================
    // 3. FORGOT PASSWORD FORM (emails a new temporary password)
    // =========================================================================
    private JPanel createForgotPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 20));
        panel.setBackground(Theme.BG_SURFACE);
        panel.setBorder(new EmptyBorder(30, 40, 30, 40));

        JPanel header = new JPanel(new GridLayout(3, 1, 0, 6));
        header.setOpaque(false);

        JLabel title = new JLabel("KHỞI TẠO LẠI MẬT KHẨU", SwingConstants.CENTER);
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.PRIMARY_COLOR);

        JLabel desc1 = new JLabel("Nhập email đã đăng ký để nhận mật khẩu mới.", SwingConstants.CENTER);
        desc1.setFont(Theme.FONT_REGULAR);
        desc1.setForeground(Theme.TEXT_MUTED);

        JLabel desc2 = new JLabel("Mật khẩu tạm thời mới sẽ được tạo ngẫu nhiên và gửi tới email của bạn.", SwingConstants.CENTER);
        desc2.setFont(Theme.FONT_SMALL);
        desc2.setForeground(Theme.TEXT_MUTED);

        header.add(title);
        header.add(desc1);
        header.add(desc2);
        panel.add(header, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridLayout(3, 1, 0, 10));
        form.setOpaque(false);

        JTextField emailField = new JTextField();
        emailField.setFont(Theme.FONT_REGULAR);
        emailField.putClientProperty("JTextField.placeholderText", "Địa chỉ email của bạn");

        JButton sendButton = Theme.createPrimaryButton("Gửi mật khẩu mới qua email");

        sendButton.addActionListener(e -> {
            String email = emailField.getText();
            if (!InputValidator.isValidEmail(email)) {
                showResultMessage(CARD_FORGOT, "Email không hợp lệ.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            runAuthTask(CARD_FORGOT, sendButton, List.of(sendButton),
                    () -> authService.requestPasswordReset(email),
                    ok -> {
                        if (ok) {
                            showResultMessage(CARD_FORGOT,
                                    "Nếu email đã đăng ký, mật khẩu tạm thời mới đã được gửi tới email của bạn.\nVui lòng đăng nhập bằng mật khẩu mới đó.",
                                    "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                        } else {
                            showResultMessage(CARD_FORGOT,
                                    "Chưa gửi được mật khẩu mới. Vui lòng thử lại sau.",
                                    "Lỗi", JOptionPane.ERROR_MESSAGE);
                        }
                    },
                    "Không gửi được mật khẩu mới lúc này. Vui lòng thử lại sau.");
        });

        JButton btnBack = new JButton("Quay lại màn hình Đăng nhập");
        btnBack.setBorderPainted(false);
        btnBack.setContentAreaFilled(false);
        btnBack.setForeground(Theme.PRIMARY_COLOR);
        btnBack.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnBack.addActionListener(e -> showCard(CARD_LOGIN));

        form.add(emailField);
        form.add(sendButton);
        form.add(btnBack);

        panel.add(form, BorderLayout.CENTER);
        return panel;
    }
}
