package edu.hcmus.chat.user.auth;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.service.AuthService;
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
 * Cửa sổ Xác thực (Đăng nhập / Đăng ký / Quên mật khẩu) cho Phân hệ Người dùng.
 * Sử dụng CardLayout để chuyển đổi mượt mà giữa các form trên cùng 1 cửa sổ.
 * 100% Java Swing thuần túy.
 */
public class AuthFrame extends JFrame {

    private static final Logger LOGGER = Logger.getLogger(AuthFrame.class.getName());

    public static final String CARD_LOGIN = "CARD_LOGIN";
    public static final String CARD_REGISTER = "CARD_REGISTER";
    public static final String CARD_FORGOT = "CARD_FORGOT";

    private final CardLayout cardLayout = new CardLayout();
    private final JPanel rootPanel = new JPanel(cardLayout);

    private final AuthService authService;
    /** Chỉ truy cập trên EDT (handler và callback của AsyncUi đều ở EDT). */
    private final Set<JButton> inFlightButtons = new HashSet<>();
    /** Card đang hiển thị, chỉ cập nhật trên EDT qua {@link #showCard(String)}. */
    private String currentCard = CARD_LOGIN;
    /** Thông điệp sinh ra khi người dùng đã rời card gốc, chờ hiển thị khi quay lại. Chỉ dùng trên EDT. */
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
     * Hiển thị thông báo cho người dùng. Tách seam này để test thay dialog
     * thật bằng bản ghi trong bộ nhớ (dialog modal sẽ chặn EDT khi test).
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
     * Chuyển card và ghi nhận card hiện tại. Nếu có thông điệp đang chờ cho
     * card đích (kết quả muộn từ thao tác trước đó), hiển thị đúng một lần
     * ngay sau khi chuyển. Không đụng Swing sau khi frame đã dispose.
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
     * Hiển thị kết quả của một thao tác theo đúng ngữ cảnh: còn ở card gốc
     * thì hiện ngay; đã chuyển sang card khác thì cất vào pending để hiện
     * khi người dùng quay lại card gốc, thay vì hiện dialog của card cũ đè
     * lên việc người dùng đang làm. Sau dispose thì không đụng giao diện.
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
     * Thu hồi đúng session vừa được login tạo ra, theo sessionId đã capture
     * ngay khi {@code login()} trả về (không đọc lại SessionContext tại thời
     * điểm callback muộn, vì phiên hiện tại có thể đã đổi). Việc thu hồi
     * chạy nền và chỉ gọi service; `logout(sessionId)` phía service cũng chỉ
     * đăng xuất cục bộ nếu phiên đó vẫn là phiên hiện tại.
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
     * Hoàn tất một lần đăng nhập thành công.
     *
     * <p>Nếu frame còn sống: mở cửa sổ chính qua callback và dispose AuthFrame,
     * kể cả khi người dùng đã chuyển card (ngoại lệ của stale-callback vì
     * session đã được tạo). Nếu callback mở cửa sổ chính thất bại, thu hồi
     * session vừa tạo theo ID, báo lỗi hệ thống chung (không phải lỗi sai mật
     * khẩu) và giữ nguyên AuthFrame để người dùng thử lại. Nếu frame đã
     * dispose trước callback: không đụng giao diện, chỉ thu hồi đúng session
     * vừa tạo để tránh session mồ côi.</p>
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
            // Mở cửa sổ chính thất bại sau khi service đã tạo session: thu hồi
            // đúng session đó thay vì chỉ log rồi dispose AuthFrame. Đặt lại
            // cờ xử lý để lần đăng nhập thử lại sau này vẫn mở được main.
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
     * Chạy một thao tác xác thực trên luồng nền qua {@link AsyncUi}.
     *
     * <p>Phải gọi trên EDT: toàn bộ dữ liệu form đã được đọc trước khi gọi,
     * {@code work} chỉ gọi service và không đụng Swing, còn {@code onResult}
     * chạy trên EDT trong callback nên được cập nhật giao diện. Nút submit
     * bị khoá (và đổi nhãn thành trạng thái đang xử lý) trong suốt quá trình,
     * submit trùng bị chặn, và nút luôn được khôi phục khi có kết quả, lỗi
     * hệ thống, hay khởi chạy thất bại.</p>
     *
     * <p>Kết quả {@code false} là lỗi nghiệp vụ do handler tự hiển thị thông
     * báo riêng; exception từ luồng nền đi qua {@code onFailure} của AsyncUi
     * (đã bóc tới nguyên nhân gốc, có khôi phục interrupt flag) và được báo
     * bằng {@code systemErrorMessage} chung chung — không lộ stack trace hay
     * chi tiết nội bộ cho người dùng.</p>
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

        // Một thao tác xác thực tại một thời điểm trên toàn AuthFrame: cùng
        // nhóm loại trừ (ví dụ cặp Gửi mã / Đặt lại mật khẩu) bị chặn im lặng
        // vì nút đã bị khoá; thao tác thuộc nhóm khác cũng không được bắt đầu
        // nhưng người dùng nhận được thông báo rõ ràng thay vì lặng thinh.
        // Điều hướng card không bị ảnh hưởng bởi chính sách này.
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
                            // Lỗi cập nhật giao diện sau khi service đã chạy xong
                            // được ghi log riêng, không biến thành lỗi hệ thống
                            // hay thất bại nghiệp vụ và không lan ra EDT.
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
            // Khởi chạy thất bại đồng bộ (ví dụ không ở trên EDT) cũng phải
            // khôi phục giao diện, thay vì để nút bị khoá vĩnh viễn.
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
            // Không truy cập Swing component sau khi frame đã đóng.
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
    // 1. FORM ĐĂNG NHẬP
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
                            // Capture ngay khi login vừa trả về, trước mọi
                            // thay đổi SessionContext sau đó; cleanup sẽ thu
                            // hồi theo đúng ID này chứ không dựa vào trạng thái
                            // hiện tại khi callback muộn chạy.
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
    // 2. FORM ĐĂNG KÝ TÀI KHOẢN MỚI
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

            // Validate sớm trên EDT với cùng quy tắc ở Service; mật khẩu
            // không trim và mật khẩu xác nhận chỉ dùng để so sánh ở đây,
            // không truyền xuống Service. Lỗi không đụng vào dữ liệu form.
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
                            // Chỉ tự điều hướng khi người dùng vẫn ở card Đăng ký;
                            // callback muộn không được kéo họ khỏi card hiện tại.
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
    // 3. FORM QUÊN MẬT KHẨU (gửi token có hạn, xác minh rồi đặt mật khẩu mới)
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

        JLabel desc1 = new JLabel("Nhập email đã đăng ký để nhận mã xác minh.", SwingConstants.CENTER);
        desc1.setFont(Theme.FONT_REGULAR);
        desc1.setForeground(Theme.TEXT_MUTED);

        JLabel desc2 = new JLabel("Mã có hiệu lực 15 phút và chỉ dùng được một lần.", SwingConstants.CENTER);
        desc2.setFont(Theme.FONT_SMALL);
        desc2.setForeground(Theme.TEXT_MUTED);

        header.add(title);
        header.add(desc1);
        header.add(desc2);
        panel.add(header, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridLayout(7, 1, 0, 10));
        form.setOpaque(false);

        JTextField emailField = new JTextField();
        emailField.setFont(Theme.FONT_REGULAR);
        emailField.putClientProperty("JTextField.placeholderText", "Địa chỉ email của bạn");

        JTextField tokenField = new JTextField();
        tokenField.setFont(Theme.FONT_REGULAR);
        tokenField.putClientProperty("JTextField.placeholderText", "Mã xác minh trong email");

        JPasswordField newPasswordField = new JPasswordField();
        newPasswordField.setFont(Theme.FONT_REGULAR);
        newPasswordField.putClientProperty("JTextField.placeholderText", "Mật khẩu mới (ít nhất 8 ký tự)");

        JPasswordField confirmNewPasswordField = new JPasswordField();
        confirmNewPasswordField.setFont(Theme.FONT_REGULAR);
        confirmNewPasswordField.putClientProperty("JTextField.placeholderText", "Nhập lại mật khẩu mới");

        JButton sendButton = Theme.createPrimaryButton("Gửi mã xác minh");
        JButton confirmButton = Theme.createPrimaryButton("Đặt lại mật khẩu");
        // Hai thao tác đặt lại mật khẩu loại trừ lẫn nhau: khi một thao tác
        // đang chạy, nút còn lại trong quy trình này cũng bị khoá.
        List<JButton> resetButtons = List.of(sendButton, confirmButton);

        sendButton.addActionListener(e -> {
            String email = emailField.getText();
            if (!InputValidator.isValidEmail(email)) {
                showResultMessage(CARD_FORGOT, "Email không hợp lệ.", "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            runAuthTask(CARD_FORGOT, sendButton, resetButtons,
                    () -> authService.requestPasswordReset(email),
                    ok -> {
                        if (ok) {
                            showResultMessage(CARD_FORGOT,
                                    "Nếu email đã đăng ký, mã xác minh đã được gửi.\nVui lòng kiểm tra hộp thư (hoặc outbox của hệ thống).",
                                    "Thông báo", JOptionPane.INFORMATION_MESSAGE);
                        } else {
                            showResultMessage(CARD_FORGOT,
                                    "Chưa gửi được mã. Vui lòng thử lại sau.",
                                    "Lỗi", JOptionPane.ERROR_MESSAGE);
                        }
                    },
                    "Không gửi được mã xác minh lúc này. Vui lòng thử lại sau.");
        });

        confirmButton.addActionListener(e -> {
            String token = tokenField.getText();
            String newPassword = new String(newPasswordField.getPassword());
            String confirmNewPassword = new String(confirmNewPasswordField.getPassword());
            if (PasswordPolicy.exceedsMaxBcryptBytes(newPassword)) {
                showResultMessage(CARD_FORGOT, "Mật khẩu mới quá dài. Vui lòng nhập mật khẩu tối đa 72 bytes.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!PasswordPolicy.isValid(newPassword)) {
                showResultMessage(CARD_FORGOT, "Mật khẩu mới phải có ít nhất 8 ký tự.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            if (!newPassword.equals(confirmNewPassword)) {
                showResultMessage(CARD_FORGOT, "Mật khẩu mới nhập lại không khớp.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            runAuthTask(CARD_FORGOT, confirmButton, resetButtons,
                    () -> authService.confirmPasswordReset(token, newPassword),
                    ok -> {
                        if (ok) {
                            showResultMessage(CARD_FORGOT,
                                    "Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại.",
                                    "Thành công", JOptionPane.INFORMATION_MESSAGE);
                            if (!disposed) {
                                tokenField.setText("");
                                newPasswordField.setText("");
                                confirmNewPasswordField.setText("");
                            }
                            // Chỉ tự điều hướng khi người dùng vẫn ở màn hình
                            // quên mật khẩu; callback muộn không kéo họ đi nơi khác.
                            if (!disposed && CARD_FORGOT.equals(currentCard)) {
                                showCard(CARD_LOGIN);
                            }
                        } else {
                            showResultMessage(CARD_FORGOT,
                                    "Mã không hợp lệ, đã hết hạn hoặc mật khẩu mới quá ngắn.",
                                    "Lỗi", JOptionPane.ERROR_MESSAGE);
                        }
                    },
                    "Không thể đặt lại mật khẩu lúc này. Vui lòng thử lại sau.");
        });

        JButton btnBack = new JButton("Quay lại màn hình Đăng nhập");
        btnBack.setBorderPainted(false);
        btnBack.setContentAreaFilled(false);
        btnBack.setForeground(Theme.PRIMARY_COLOR);
        btnBack.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnBack.addActionListener(e -> showCard(CARD_LOGIN));

        form.add(emailField);
        form.add(sendButton);
        form.add(tokenField);
        form.add(newPasswordField);
        form.add(confirmNewPasswordField);
        form.add(confirmButton);
        form.add(btnBack);

        panel.add(form, BorderLayout.CENTER);
        return panel;
    }
}
