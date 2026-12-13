package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.LogoutResult;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionValidationResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Kiểm thử validate sớm của ChangePasswordDialog bằng chính sách dùng chung:
 * mật khẩu mới vượt 72 byte UTF-8 (giới hạn BCrypt) hoặc chưa đủ 8 Unicode
 * code points phải bị chặn ở UI với thông báo đúng ngữ cảnh, không gọi
 * Service và không mất dữ liệu đã nhập.
 */
class ChangePasswordDialogTest {

    private FakeAuthService authService;
    private ChangePasswordDialog dialog;

    @BeforeEach
    void setUp() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Swing dialog tests require a display");
        SessionContext.signOut();
        SessionContext.signIn(1, "alice", 42L);
        authService = new FakeAuthService();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (dialog != null) {
            runOnEdt(dialog::dispose);
        }
        SessionContext.signOut();
    }

    @Test
    void overlongNewPasswordIsRejectedAtUiWithoutCallingService() throws Exception {
        dialog = callOnEdt(() -> new ChangePasswordDialog(null, authService));
        JPasswordField oldField = field(dialog, "oldPasswordField");
        JPasswordField newField = field(dialog, "newPasswordField");
        JPasswordField confirmField = field(dialog, "confirmPasswordField");
        JLabel statusLabel = field(dialog, "statusLabel");
        JButton saveButton = field(dialog, "saveButton");

        runOnEdt(() -> {
            oldField.setText("oldPassword123");
            newField.setText("a".repeat(73));
            confirmField.setText("a".repeat(73));
        });
        runOnEdt(saveButton::doClick);

        assertEquals(0, authService.changeCalls.get(),
                "mật khẩu mới 73 byte phải bị chặn ở UI, không gọi Service");
        assertEquals("Mật khẩu mới quá dài. Vui lòng nhập mật khẩu tối đa 72 bytes.",
                callOnEdt(statusLabel::getText));
        assertTrue(callOnEdt(saveButton::isEnabled), "nút Lưu không bị khoá khi validate lỗi");
        assertEquals("a".repeat(73), callOnEdt(() -> new String(newField.getPassword())),
                "dữ liệu đã nhập không được mất khi validate lỗi");
    }

    @Test
    void tooShortSupplementaryPasswordIsRejectedByCodePoints() throws Exception {
        dialog = callOnEdt(() -> new ChangePasswordDialog(null, authService));
        JPasswordField oldField = field(dialog, "oldPasswordField");
        JPasswordField newField = field(dialog, "newPasswordField");
        JPasswordField confirmField = field(dialog, "confirmPasswordField");
        JLabel statusLabel = field(dialog, "statusLabel");
        JButton saveButton = field(dialog, "saveButton");

        // 7 emoji: String.length() = 14 nhưng chỉ có 7 Unicode code points.
        String sevenEmoji = "😀".repeat(7);
        runOnEdt(() -> {
            oldField.setText("oldPassword123");
            newField.setText(sevenEmoji);
            confirmField.setText(sevenEmoji);
        });
        runOnEdt(saveButton::doClick);

        assertEquals(0, authService.changeCalls.get(),
                "7 code points chưa đạt tối thiểu dù dài 14 UTF-16 code units");
        assertEquals("Mật khẩu mới phải có ít nhất 8 ký tự.", callOnEdt(statusLabel::getText));
    }

    // ---------------------------------------------------------------- helpers

    private static <T> T field(Object target, String name) throws Exception {
        return callOnEdt(() -> {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            T value = (T) field.get(target);
            return value;
        });
    }

    private static <T> T callOnEdt(Callable<T> task) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(task.call());
            } catch (Throwable t) {
                error.set(t);
            }
        });
        if (error.get() != null) {
            throw new AssertionError("EDT task failed", error.get());
        }
        return result.get();
    }

    private static void runOnEdt(Runnable task) throws Exception {
        callOnEdt(() -> {
            task.run();
            return null;
        });
    }

    private static final class FakeAuthService implements AuthService {
        final AtomicInteger changeCalls = new AtomicInteger();

        @Override
        public boolean changePassword(String username, String oldPassword, String newPassword) {
            changeCalls.incrementAndGet();
            return true;
        }

        @Override
        public boolean login(String username, String password) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean register(String username, String password, String fullName, String email,
                                String address, LocalDate dateOfBirth, GenderType gender) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean requestPasswordReset(String email) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean confirmPasswordReset(String token, String newPassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean changePassword(String username, String oldPassword, String newPassword,
                                      long currentSessionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public LogoutResult logout() {
            throw new UnsupportedOperationException();
        }

        @Override
        public LogoutResult logout(long sessionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SessionValidationResult validateSession() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SessionValidationResult validateSession(long expectedSessionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SessionValidationResult touchSession() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SessionValidationResult touchSession(long expectedSessionId) {
            throw new UnsupportedOperationException();
        }
    }
}
