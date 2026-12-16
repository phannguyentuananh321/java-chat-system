package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.model.UserProfile;
import edu.hcmus.chat.user.service.ProfileUpdateResult;
import edu.hcmus.chat.user.service.UserProfileService;
import edu.hcmus.chat.user.validation.InputValidator;
import edu.hcmus.chat.user.service.UserServiceFactory;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Dialog to view/edit the signed-in user's profile.
 *
 * <p>Email can be edited but must stay unique across accounts. All database work runs through {@link AsyncUi}
 * so the EDT never blocks. Every save sends {@code expectedVersion}; if
 * another device saved first, the dialog reports stale data and reloads instead of overwriting.</p>
 */
public class ProfileDialog extends JDialog {

    private static final Logger LOGGER = Logger.getLogger(ProfileDialog.class.getName());

    private final UserProfileService profileService;

    private final JTextField usernameField = new JTextField();
    private final JTextField fullNameField = new JTextField();
    private final JTextField emailField = new JTextField();
    private final JTextField addressField = new JTextField();
    private final JTextField dateOfBirthField = new JTextField();
    private final JComboBox<GenderType> genderCombo = new JComboBox<>(GenderType.values());
    private final JLabel statusLabel = new JLabel(" ");
    private final JButton saveButton = Theme.createPrimaryButton("Lưu thay đổi");
    private final JButton closeButton = Theme.createSecondaryButton("Đóng");

    private int expectedVersion = -1;
    private boolean loaded;
    private boolean busy;

    public ProfileDialog(Window owner) {
        this(owner, UserServiceFactory.getProfileService());
    }

    public ProfileDialog(Window owner, UserProfileService profileService) {
        super(owner, "Hồ sơ cá nhân", ModalityType.APPLICATION_MODAL);
        this.profileService = profileService;
        initUI();
        loadProfile("Đang tải hồ sơ...");
    }

    private void initUI() {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        JPanel root = new JPanel(new BorderLayout(0, 16));
        root.setBackground(Theme.BG_SURFACE);
        root.setBorder(new EmptyBorder(20, 28, 20, 28));

        JLabel title = new JLabel("HỒ SƠ CÁ NHÂN");
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.PRIMARY_COLOR);
        root.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(4, 0, 4, 12);
        constraints.anchor = GridBagConstraints.WEST;
        constraints.fill = GridBagConstraints.HORIZONTAL;

        int row = 0;
        row = addRow(form, constraints, row, "Tên đăng nhập", readOnlyField(usernameField));
        row = addRow(form, constraints, row, "Email", emailField);
        row = addRow(form, constraints, row, "Họ và tên", fullNameField);
        row = addRow(form, constraints, row, "Địa chỉ", addressField);
        row = addRow(form, constraints, row, "Ngày sinh (yyyy-MM-dd)", dateOfBirthField);
        row = addRow(form, constraints, row, "Giới tính", genderCombo);

        root.add(form, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(0, 10));
        footer.setOpaque(false);

        statusLabel.setFont(Theme.FONT_SMALL);
        statusLabel.setForeground(Theme.TEXT_MUTED);
        footer.add(statusLabel, BorderLayout.NORTH);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        saveButton.addActionListener(e -> save());
        closeButton.addActionListener(e -> dispose());
        buttons.add(closeButton);
        buttons.add(saveButton);
        footer.add(buttons, BorderLayout.CENTER);

        root.add(footer, BorderLayout.SOUTH);
        setContentPane(root);
        setSize(480, 420);
        setLocationRelativeTo(getOwner());
    }

    private static JTextField readOnlyField(JTextField field) {
        field.setEditable(false);
        field.setFocusable(false);
        field.setBackground(Theme.BG_MAIN);
        return field;
    }

    private int addRow(JPanel form, GridBagConstraints constraints, int row, String label, JComponent field) {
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
        return row + 1;
    }

    private void loadProfile(String loadingMessage) {
        setBusy(true, loadingMessage, Theme.TEXT_MUTED);
        AsyncUi.runAsync(profileService::getCurrentProfile,
                maybeProfile -> {
                    if (maybeProfile.isEmpty()) {
                        setBusy(false, "Chưa đăng nhập hoặc không tìm thấy hồ sơ.", Theme.DANGER_COLOR);
                        disableSaving();
                        return;
                    }
                    applyProfile(maybeProfile.get());
                    setBusy(false, " ", Theme.TEXT_MUTED);
                },
                error -> {
                    logFailure("Không tải được hồ sơ", error);
                    setBusy(false, "Không tải được hồ sơ do lỗi hệ thống. Vui lòng thử lại.", Theme.DANGER_COLOR);
                    disableSaving();
                });
    }

    private void applyProfile(UserProfile profile) {
        usernameField.setText(profile.username() == null ? "" : profile.username());
        fullNameField.setText(profile.fullName() == null ? "" : profile.fullName());
        emailField.setText(profile.email() == null ? "" : profile.email());
        addressField.setText(profile.address() == null ? "" : profile.address());
        dateOfBirthField.setText(profile.dateOfBirth() == null ? "" : profile.dateOfBirth().toString());
        genderCombo.setSelectedItem(profile.gender() == null ? GenderType.OTHER : profile.gender());
        expectedVersion = profile.version();
        loaded = true;
        fullNameField.setEnabled(true);
        emailField.setEnabled(true);
        addressField.setEnabled(true);
        dateOfBirthField.setEnabled(true);
        genderCombo.setEnabled(true);
        saveButton.setEnabled(true);
    }

    private void save() {
        if (busy || !loaded) {
            return;
        }

        String fullName = fullNameField.getText();
        if (fullName == null || fullName.trim().isEmpty()) {
            setStatus("Họ và tên không được để trống.", Theme.DANGER_COLOR);
            return;
        }
        String email = emailField.getText();
        if (!InputValidator.isValidEmail(email == null ? "" : email.trim())) {
            setStatus("Email không hợp lệ.", Theme.DANGER_COLOR);
            return;
        }

        LocalDate dateOfBirth;
        try {
            String text = dateOfBirthField.getText() == null ? "" : dateOfBirthField.getText().trim();
            dateOfBirth = text.isEmpty() ? null : LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            setStatus("Ngày sinh không hợp lệ. Định dạng đúng là yyyy-MM-dd.", Theme.DANGER_COLOR);
            return;
        }
        if (dateOfBirth != null && dateOfBirth.isAfter(LocalDate.now())) {
            setStatus("Ngày sinh không được ở tương lai.", Theme.DANGER_COLOR);
            return;
        }

        int versionAtSave = expectedVersion;
        String address = addressField.getText();
        GenderType gender = (GenderType) genderCombo.getSelectedItem();

        setBusy(true, "Đang lưu...", Theme.TEXT_MUTED);
        AsyncUi.runAsync(
                () -> profileService.updateCurrentProfile(versionAtSave, fullName, email, address, dateOfBirth, gender),
                result -> handleSaveResult(result),
                error -> {
                    logFailure("Không lưu được hồ sơ", error);
                    setBusy(false, "Lỗi hệ thống khi lưu hồ sơ. Vui lòng thử lại.", Theme.DANGER_COLOR);
                });
    }

    private void handleSaveResult(ProfileUpdateResult result) {
        switch (result) {
            case SUCCESS -> {
                // Could be a no-op (version unchanged) or a real write (version +1),
                // so re-read to obtain the exact version instead of guessing.
                if (UserServiceFactory.getChatService() instanceof edu.hcmus.chat.user.service.SocketChatService socketChatService) {
                    socketChatService.notifyDataChanged("profile", 0, java.util.List.of());
                }
                setBusy(false, "Đã lưu hồ sơ.", Theme.SUCCESS_COLOR);
                reloadAfterWrite(true);
            }
            case STALE_DATA -> {
                setBusy(false, "Hồ sơ đã được thay đổi ở thiết bị khác. Đang tải lại...", Theme.DANGER_COLOR);
                reloadAfterWrite(false);
            }
            case NOT_FOUND -> {
                setBusy(false, "Tài khoản không còn tồn tại.", Theme.DANGER_COLOR);
                disableSaving();
            }
            case NOT_AUTHENTICATED -> {
                setBusy(false, "Phiên đăng nhập không còn hiệu lực. Vui lòng đăng nhập lại.", Theme.DANGER_COLOR);
                disableSaving();
            }
            case INVALID_INPUT -> setBusy(false, "Dữ liệu không hợp lệ. Vui lòng kiểm tra lại.", Theme.DANGER_COLOR);
            case EMAIL_EXISTS -> setBusy(false, "Email đã được sử dụng bởi tài khoản khác.", Theme.DANGER_COLOR);
            case DB_ERROR -> setBusy(false, "Không lưu được do lỗi CSDL. Vui lòng thử lại.", Theme.DANGER_COLOR);
        }
    }

    private void reloadAfterWrite(boolean keepStatusMessage) {
        loaded = false;
        fullNameField.setEnabled(false);
        addressField.setEnabled(false);
        dateOfBirthField.setEnabled(false);
        genderCombo.setEnabled(false);
        saveButton.setEnabled(false);
        AsyncUi.runAsync(profileService::getCurrentProfile,
                maybeProfile -> {
                    if (maybeProfile.isEmpty()) {
                        disableSaving();
                        setStatus(keepStatusMessage
                                ? "Đã lưu nhưng không tải lại được hồ sơ."
                                : "Không tải lại được hồ sơ.", Theme.DANGER_COLOR);
                        return;
                    }
                    applyProfile(maybeProfile.get());
                    if (!keepStatusMessage) {
                        setStatus("Đã tải lại hồ sơ mới nhất.", Theme.TEXT_MUTED);
                    }
                },
                error -> {
                    logFailure("Không tải lại được hồ sơ", error);
                    disableSaving();
                    setStatus(keepStatusMessage
                            ? "Đã lưu nhưng không tải lại được hồ sơ do lỗi hệ thống."
                            : "Không tải lại được hồ sơ do lỗi hệ thống.", Theme.DANGER_COLOR);
                });
    }

    private void setBusy(boolean busy, String message, Color color) {
        this.busy = busy;
        fullNameField.setEnabled(!busy && loaded);
        emailField.setEnabled(!busy && loaded);
        addressField.setEnabled(!busy && loaded);
        dateOfBirthField.setEnabled(!busy && loaded);
        genderCombo.setEnabled(!busy && loaded);
        saveButton.setEnabled(!busy && loaded);
        setStatus(message, color);
    }

    private void disableSaving() {
        loaded = false;
        fullNameField.setEnabled(false);
        emailField.setEnabled(false);
        addressField.setEnabled(false);
        dateOfBirthField.setEnabled(false);
        genderCombo.setEnabled(false);
        saveButton.setEnabled(false);
    }

    private void setStatus(String message, Color color) {
        statusLabel.setText(message == null || message.isBlank() ? " " : message);
        statusLabel.setForeground(color);
    }

    private static void logFailure(String action, Throwable error) {
        LOGGER.log(Level.WARNING, action, error);
    }
}
