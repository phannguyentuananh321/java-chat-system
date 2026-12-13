package edu.hcmus.chat.user.auth;

import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.LogoutResult;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionValidationResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Kiểm thử AuthFrame chạy các thao tác xác thực trên luồng nền qua AsyncUi:
 * service không chạy trên EDT, nút bị khoá/chống submit trùng trong lúc chạy,
 * callback hiển thị thông báo ở EDT, nút luôn được khôi phục, dữ liệu form
 * không bị mất khi thất bại, và lỗi hệ thống không lộ chi tiết nội bộ.
 *
 * <p>Dialog thật (modal) được thay bằng {@link RecordingAuthFrame} để không
 * chặn EDT khi test; các lần đọc trạng thái nút đều qua EDT (queue FIFO) nên
 * không phụ thuộc timing như race đã gặp ở SessionMonitorTest.</p>
 */
class AuthFrameTest {

    private FakeAuthService authService;
    private RecordingAuthFrame frame;

    @BeforeEach
    void setUp() {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Swing frame tests require a display");
        SessionContext.signOut();
        authService = new FakeAuthService();
    }

    @AfterEach
    void tearDown() throws Exception {
        disposeFrame();
        SessionContext.signOut();
    }

    @Test
    void loginRunsInBackgroundDisablesButtonAndBlocksDoubleSubmit() throws Exception {
        authService.loginResult = false;
        authService.loginEntered = new CountDownLatch(1);
        authService.loginRelease = new CountDownLatch(1);
        frame = createFrame();

        JTextField usernameField = findTextField(frame, "Tên đăng nhập");
        JPasswordField passwordField = findPasswordField(frame, 0);
        JButton loginButton = findButton(frame, "Đăng nhập");
        runOnEdt(() -> {
            usernameField.setText("alice");
            passwordField.setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);

            assertTrue(authService.loginEntered.await(10, TimeUnit.SECONDS),
                    "service phải được gọi ở luồng nền");
            assertFalse(authService.loginOnEdt.get(), "login không được chạy trên EDT");
            assertEquals("alice", authService.loginUsername.get(),
                    "giá trị form phải được đọc trên EDT trước khi chạy nền");
            assertFalse(callOnEdt(loginButton::isEnabled), "nút phải bị khoá khi đang xử lý");
            assertEquals("Đang xử lý...", callOnEdt(loginButton::getText));

            runOnEdt(loginButton::doClick);
            assertEquals(1, authService.loginCalls.get(), "submit trùng phải bị chặn");

            authService.loginRelease.countDown();
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));

            assertEquals(List.of("Tên đăng nhập hoặc mật khẩu không hợp lệ!"), frame.messages);
            assertTrue(frame.messageOnEdt.get(), "callback thông báo phải chạy trên EDT");
            assertTrue(callOnEdt(loginButton::isEnabled), "nút phải bật lại sau khi hoàn thành");
            assertEquals("Đăng nhập", callOnEdt(loginButton::getText));
            assertEquals("alice", callOnEdt(usernameField::getText), "không được mất dữ liệu form khi thất bại");
            assertEquals("secret", callOnEdt(() -> new String(passwordField.getPassword())));
        } finally {
            if (authService.loginRelease != null) {
                authService.loginRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void registerFailureRunsInBackgroundAndKeepsFormData() throws Exception {
        authService.registerResult = false;
        frame = createFrame();

        JTextField usernameField = findTextField(frame, "Tên đăng nhập (chữ cái, số)");
        JTextField fullNameField = findTextField(frame, "Họ và tên");
        JTextField emailField = findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)");
        JTextField dateField = findTextField(frame, "Ngày sinh (yyyy-MM-dd, có thể bỏ trống)");
        JButton registerButton = findButton(frame, "Tạo tài khoản");
        runOnEdt(findButton(frame, "Chưa có tài khoản? Đăng ký ngay")::doClick);
        runOnEdt(() -> {
            usernameField.setText("alice");
            fullNameField.setText("Alice Nguyen");
            emailField.setText("alice@student.edu.vn");
            dateField.setText("2000-01-02");
            findPasswordField(frame, 1).setText("password123");
            findPasswordField(frame, 2).setText("password123");
        });

        try {
            runOnEdt(registerButton::doClick);
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));

            assertEquals(List.of("Không thể đăng ký. Tên đăng nhập hoặc email có thể đã được sử dụng."),
                    frame.messages);
            assertFalse(authService.registerOnEdt.get(), "register không được chạy trên EDT");
            assertEquals(LocalDate.of(2000, 1, 2), authService.registerDateOfBirth.get());
            assertTrue(callOnEdt(registerButton::isEnabled), "nút phải bật lại sau khi hoàn thành");
            assertEquals("Tạo tài khoản", callOnEdt(registerButton::getText));
            assertEquals("alice", callOnEdt(usernameField::getText), "không được mất dữ liệu form khi thất bại");
            assertEquals("alice@student.edu.vn", callOnEdt(emailField::getText));
        } finally {
            disposeFrame();
        }
    }

    @Test
    void requestResetSuccessReenablesButton() throws Exception {
        authService.requestResult = true;
        frame = createFrame();

        JTextField emailField = findTextField(frame, "Địa chỉ email của bạn");
        JButton sendButton = findButton(frame, "Gửi mã xác minh");
        runOnEdt(findButton(frame, "Quên mật khẩu?")::doClick);
        runOnEdt(() -> emailField.setText("alice@student.edu.vn"));

        try {
            runOnEdt(sendButton::doClick);
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));

            assertEquals(List.of("Nếu email đã đăng ký, mã xác minh đã được gửi.\n"
                    + "Vui lòng kiểm tra hộp thư (hoặc outbox của hệ thống)."), frame.messages);
            assertFalse(authService.requestOnEdt.get(), "requestPasswordReset không được chạy trên EDT");
            assertEquals("alice@student.edu.vn", authService.requestEmail.get());
            assertTrue(callOnEdt(sendButton::isEnabled), "nút phải bật lại sau khi hoàn thành");
            assertEquals("Gửi mã xác minh", callOnEdt(sendButton::getText));
        } finally {
            disposeFrame();
        }
    }

    @Test
    void confirmSuccessClearsTokenFieldsAfterBackgroundReset() throws Exception {
        authService.confirmResult = true;
        frame = createFrame();

        JTextField tokenField = findTextField(frame, "Mã xác minh trong email");
        JPasswordField newPasswordField = findPasswordField(frame, 3);
        JPasswordField confirmNewPasswordField = findPasswordField(frame, 4);
        JButton confirmButton = findButton(frame, "Đặt lại mật khẩu");
        runOnEdt(findButton(frame, "Quên mật khẩu?")::doClick);
        runOnEdt(() -> {
            tokenField.setText("123456");
            newPasswordField.setText("newPassword123");
            confirmNewPasswordField.setText("newPassword123");
        });

        try {
            runOnEdt(confirmButton::doClick);
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));

            assertEquals(List.of("Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại."), frame.messages);
            assertFalse(authService.confirmOnEdt.get(), "confirmPasswordReset không được chạy trên EDT");
            assertEquals("123456", authService.confirmToken.get());
            assertEquals("", callOnEdt(tokenField::getText), "token phải được xoá sau khi đặt lại thành công");
            assertEquals("", callOnEdt(() -> new String(confirmNewPasswordField.getPassword())),
                    "ô xác nhận mật khẩu mới cũng phải được xoá sau khi đặt lại thành công");
            assertEquals("", callOnEdt(() -> new String(newPasswordField.getPassword())));
            assertTrue(callOnEdt(confirmButton::isEnabled), "nút phải bật lại sau khi hoàn thành");
            assertEquals("Đặt lại mật khẩu", callOnEdt(confirmButton::getText));
        } finally {
            disposeFrame();
        }
    }

    @Test
    void systemErrorShowsGenericMessageWithoutInternalDetailsAndReenablesButton() throws Exception {
        authService.loginFailure = new RuntimeException("database secret detail xyz");
        frame = createFrame();

        JTextField usernameField = findTextField(frame, "Tên đăng nhập");
        JButton loginButton = findButton(frame, "Đăng nhập");
        runOnEdt(() -> {
            usernameField.setText("alice");
            findPasswordField(frame, 0).setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));

            assertEquals(List.of("Không thể đăng nhập lúc này. Vui lòng thử lại sau."), frame.messages);
            assertFalse(frame.messages.toString().contains("secret"),
                    "không được lộ chi tiết lỗi nội bộ cho người dùng");
            assertFalse(authService.loginOnEdt.get(), "login không được chạy trên EDT");
            assertTrue(callOnEdt(loginButton::isEnabled), "nút phải bật lại kể cả khi lỗi hệ thống");
            assertEquals("Đăng nhập", callOnEdt(loginButton::getText));
            assertEquals("alice", callOnEdt(usernameField::getText), "không được mất dữ liệu form khi lỗi hệ thống");
        } finally {
            disposeFrame();
        }
    }

    @Test
    void requestResetBlocksConfirmWhileRunning() throws Exception {
        authService.requestResult = true;
        authService.requestEntered = new CountDownLatch(1);
        authService.requestRelease = new CountDownLatch(1);
        frame = createFrame();

        JButton sendButton = findButton(frame, "Gửi mã xác minh");
        JButton confirmButton = findButton(frame, "Đặt lại mật khẩu");
        JTextField emailField = findTextField(frame, "Địa chỉ email của bạn");
        JTextField tokenField = findTextField(frame, "Mã xác minh trong email");
        JPasswordField newPasswordField = findPasswordField(frame, 3);
        runOnEdt(findButton(frame, "Quên mật khẩu?")::doClick);
        runOnEdt(() -> emailField.setText("alice@student.edu.vn"));

        try {
            runOnEdt(sendButton::doClick);
            assertTrue(authService.requestEntered.await(10, TimeUnit.SECONDS));
            assertFalse(callOnEdt(sendButton::isEnabled), "nút Gửi mã phải bị khoá khi đang chạy");
            assertFalse(callOnEdt(confirmButton::isEnabled),
                    "Confirm Reset phải bị khoá trong lúc Request Reset đang chạy");

            runOnEdt(confirmButton::doClick);
            assertEquals(0, authService.confirmCalls.get(),
                    "Confirm Reset không được gọi service khi Request Reset đang chạy");

            authService.requestRelease.countDown();
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));
            assertTrue(callOnEdt(sendButton::isEnabled), "cả hai nút phải bật lại sau khi hoàn thành");
            assertTrue(callOnEdt(confirmButton::isEnabled));
            assertEquals("Gửi mã xác minh", callOnEdt(sendButton::getText));
            assertEquals("Đặt lại mật khẩu", callOnEdt(confirmButton::getText));

            // Sau khi Request kết thúc, Confirm submit lại bình thường.
            runOnEdt(() -> {
                tokenField.setText("123456");
                newPasswordField.setText("newPassword123");
                findPasswordField(frame, 4).setText("newPassword123");
            });
            runOnEdt(confirmButton::doClick);
            waitForMessageCount(2);
            assertEquals(1, authService.confirmCalls.get());
        } finally {
            if (authService.requestRelease != null) {
                authService.requestRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void confirmResetBlocksRequestWhileRunning() throws Exception {
        authService.confirmResult = true;
        authService.confirmEntered = new CountDownLatch(1);
        authService.confirmRelease = new CountDownLatch(1);
        frame = createFrame();

        JButton sendButton = findButton(frame, "Gửi mã xác minh");
        JButton confirmButton = findButton(frame, "Đặt lại mật khẩu");
        JTextField tokenField = findTextField(frame, "Mã xác minh trong email");
        JPasswordField newPasswordField = findPasswordField(frame, 3);
        JPasswordField confirmNewPasswordField = findPasswordField(frame, 4);
        runOnEdt(findButton(frame, "Quên mật khẩu?")::doClick);
        runOnEdt(() -> {
            tokenField.setText("123456");
            newPasswordField.setText("newPassword123");
            confirmNewPasswordField.setText("newPassword123");
        });

        try {
            runOnEdt(confirmButton::doClick);
            assertTrue(authService.confirmEntered.await(10, TimeUnit.SECONDS));
            assertFalse(callOnEdt(confirmButton::isEnabled), "nút Đặt lại mật khẩu phải bị khoá khi đang chạy");
            assertFalse(callOnEdt(sendButton::isEnabled),
                    "Request Reset phải bị khoá trong lúc Confirm Reset đang chạy");

            runOnEdt(sendButton::doClick);
            assertEquals(0, authService.requestCalls.get(),
                    "Request Reset không được gọi service khi Confirm Reset đang chạy");

            authService.confirmRelease.countDown();
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));
            assertEquals(List.of("Đặt lại mật khẩu thành công. Vui lòng đăng nhập lại."), frame.messages);
            assertTrue(callOnEdt(sendButton::isEnabled), "cả hai nút phải bật lại sau khi hoàn thành");
            assertTrue(callOnEdt(confirmButton::isEnabled));
            assertCurrentCard(AuthFrame.CARD_LOGIN);
        } finally {
            if (authService.confirmRelease != null) {
                authService.confirmRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void loginFailureAfterNavigationIsPendingAndDoesNotForceUserBack() throws Exception {
        authService.loginResult = false;
        authService.loginEntered = new CountDownLatch(1);
        authService.loginRelease = new CountDownLatch(1);
        frame = createFrame();

        JTextField loginUsernameField = findTextField(frame, "Tên đăng nhập");
        JPasswordField loginPasswordField = findPasswordField(frame, 0);
        JTextField registerUsernameField = findTextField(frame, "Tên đăng nhập (chữ cái, số)");
        JButton loginButton = findButton(frame, "Đăng nhập");
        JButton goRegisterButton = findButton(frame, "Chưa có tài khoản? Đăng ký ngay");
        JButton backToLoginButton = findButton(frame, "Đã có tài khoản? Quay lại Đăng nhập");
        runOnEdt(() -> {
            loginUsernameField.setText("alice");
            loginPasswordField.setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);
            assertTrue(authService.loginEntered.await(10, TimeUnit.SECONDS));

            // Điều hướng vẫn hoạt động trong lúc login đang chạy nền.
            runOnEdt(goRegisterButton::doClick);
            assertCurrentCard(AuthFrame.CARD_REGISTER);
            runOnEdt(() -> registerUsernameField.setText("bob-reg"));

            authService.loginRelease.countDown();
            waitForPending(AuthFrame.CARD_LOGIN);

            assertCurrentCard(AuthFrame.CARD_REGISTER);
            assertEquals(List.of(), frame.messages, "không hiện dialog của card cũ đè lên card hiện tại");
            assertEquals("bob-reg", callOnEdt(registerUsernameField::getText),
                    "callback muộn không được ghi đè form người dùng đang thao tác");
            assertTrue(callOnEdt(loginButton::isEnabled), "nút login phải được khôi phục kể cả khi kết quả muộn");
            assertEquals("Đăng nhập", callOnEdt(loginButton::getText));

            runOnEdt(backToLoginButton::doClick);
            assertCurrentCard(AuthFrame.CARD_LOGIN);
            assertEquals(List.of("Tên đăng nhập hoặc mật khẩu không hợp lệ!"), frame.messages,
                    "thông báo chờ phải hiển thị đúng một lần khi quay lại card gốc");
            assertEquals("alice", callOnEdt(loginUsernameField::getText),
                    "dữ liệu form login không được mất khi thất bại");
        } finally {
            if (authService.loginRelease != null) {
                authService.loginRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void registerSuccessAfterNavigationDoesNotAutoNavigate() throws Exception {
        authService.registerResult = true;
        authService.registerEntered = new CountDownLatch(1);
        authService.registerRelease = new CountDownLatch(1);
        frame = createFrame();

        JTextField registerUsernameField = findTextField(frame, "Tên đăng nhập (chữ cái, số)");
        JButton registerButton = findButton(frame, "Tạo tài khoản");
        JButton goRegisterButton = findButton(frame, "Chưa có tài khoản? Đăng ký ngay");
        JButton backToLoginButton = findButton(frame, "Đã có tài khoản? Quay lại Đăng nhập");
        JButton goForgotButton = findButton(frame, "Quên mật khẩu?");
        JButton forgotBackButton = findButton(frame, "Quay lại màn hình Đăng nhập");

        runOnEdt(goRegisterButton::doClick);
        runOnEdt(() -> {
            registerUsernameField.setText("carol");
            findTextField(frame, "Họ và tên").setText("Carol Nguyen");
            findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)").setText("carol@student.edu.vn");
            findPasswordField(frame, 1).setText("password123");
            findPasswordField(frame, 2).setText("password123");
        });

        try {
            runOnEdt(registerButton::doClick);
            assertTrue(authService.registerEntered.await(10, TimeUnit.SECONDS));

            runOnEdt(backToLoginButton::doClick);
            runOnEdt(goForgotButton::doClick);
            assertCurrentCard(AuthFrame.CARD_FORGOT);

            authService.registerRelease.countDown();
            waitForPending(AuthFrame.CARD_REGISTER);

            assertCurrentCard(AuthFrame.CARD_FORGOT);
            assertEquals(List.of(), frame.messages, "thành công muộn không được ép quay về Login");
            assertTrue(callOnEdt(registerButton::isEnabled), "nút đăng ký phải được khôi phục");

            runOnEdt(forgotBackButton::doClick);
            runOnEdt(goRegisterButton::doClick);
            assertCurrentCard(AuthFrame.CARD_REGISTER);
            assertEquals(List.of("Đăng ký thành công! Vui lòng đăng nhập."), frame.messages);
        } finally {
            if (authService.registerRelease != null) {
                authService.registerRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void requestResetLateResultDoesNotOverwriteCurrentCard() throws Exception {
        authService.requestResult = true;
        authService.requestEntered = new CountDownLatch(1);
        authService.requestRelease = new CountDownLatch(1);
        frame = createFrame();

        JTextField emailField = findTextField(frame, "Địa chỉ email của bạn");
        JButton sendButton = findButton(frame, "Gửi mã xác minh");
        JButton goForgotButton = findButton(frame, "Quên mật khẩu?");
        JButton forgotBackButton = findButton(frame, "Quay lại màn hình Đăng nhập");

        runOnEdt(goForgotButton::doClick);
        runOnEdt(() -> emailField.setText("alice@student.edu.vn"));

        try {
            runOnEdt(sendButton::doClick);
            assertTrue(authService.requestEntered.await(10, TimeUnit.SECONDS));

            runOnEdt(forgotBackButton::doClick);
            assertCurrentCard(AuthFrame.CARD_LOGIN);

            authService.requestRelease.countDown();
            waitForPending(AuthFrame.CARD_FORGOT);

            assertCurrentCard(AuthFrame.CARD_LOGIN);
            assertEquals(List.of(), frame.messages, "kết quả muộn không được ghi đè card hiện tại");
            assertTrue(callOnEdt(sendButton::isEnabled), "nút gửi mã phải được khôi phục");

            runOnEdt(goForgotButton::doClick);
            assertCurrentCard(AuthFrame.CARD_FORGOT);
            assertEquals(1, frame.messages.size(), "thông báo chờ hiển thị đúng một lần khi quay lại");
            assertTrue(frame.messages.get(0).startsWith("Nếu email đã đăng ký"));
        } finally {
            if (authService.requestRelease != null) {
                authService.requestRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void loginSuccessAfterNavigationCompletesExactlyOnce() throws Exception {
        authService.loginResult = true;
        authService.loginEntered = new CountDownLatch(1);
        authService.loginRelease = new CountDownLatch(1);
        frame = createFrame();

        AtomicInteger successCalls = new AtomicInteger();
        CountDownLatch successLatch = new CountDownLatch(1);
        runOnEdt(() -> frame.setOnLoginSuccess(() -> {
            successCalls.incrementAndGet();
            successLatch.countDown();
        }));

        JTextField usernameField = findTextField(frame, "Tên đăng nhập");
        JButton loginButton = findButton(frame, "Đăng nhập");
        JButton goRegisterButton = findButton(frame, "Chưa có tài khoản? Đăng ký ngay");
        runOnEdt(() -> {
            usernameField.setText("alice");
            findPasswordField(frame, 0).setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);
            assertTrue(authService.loginEntered.await(10, TimeUnit.SECONDS));

            runOnEdt(goRegisterButton::doClick);
            assertCurrentCard(AuthFrame.CARD_REGISTER);

            authService.loginRelease.countDown();
            assertTrue(successLatch.await(10, TimeUnit.SECONDS),
                    "login thành công sau khi chuyển card vẫn phải hoàn tất đăng nhập");
            runOnEdt(() -> { });

            assertEquals(1, successCalls.get(), "callback đăng nhập phải chạy đúng một lần");
            assertEquals(0, authService.logoutCalls.get(), "không được thu hồi session khi đăng nhập hoàn tất");
            assertEquals(List.of(), frame.messages);
            assertTrue(callOnEdt(() -> isDisposed(frame)));
        } finally {
            if (authService.loginRelease != null) {
                authService.loginRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void disposedFrameLoginSuccessDoesNotTouchUiAndRevokesSession() throws Exception {
        authService.loginResult = true;
        authService.simulateSession = true;
        authService.sessionIdOnLogin = 1001L;
        authService.loginEntered = new CountDownLatch(1);
        authService.loginRelease = new CountDownLatch(1);
        frame = createFrame();

        AtomicInteger successCalls = new AtomicInteger();
        runOnEdt(() -> frame.setOnLoginSuccess(successCalls::incrementAndGet));

        JTextField usernameField = findTextField(frame, "Tên đăng nhập");
        JButton loginButton = findButton(frame, "Đăng nhập");
        runOnEdt(() -> {
            usernameField.setText("alice");
            findPasswordField(frame, 0).setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);
            assertTrue(authService.loginEntered.await(10, TimeUnit.SECONDS));

            runOnEdt(frame::dispose);
            authService.loginRelease.countDown();

            assertTrue(authService.logoutLatch.await(10, TimeUnit.SECONDS),
                    "session vừa tạo phải được thu hồi an toàn khi frame đã dispose");
            runOnEdt(() -> { });

            assertEquals(1, authService.logoutCalls.get());
            assertEquals(List.of(1001L), authService.revokedSessions,
                    "phải thu hồi đúng session vừa tạo theo sessionId đã capture");
            assertFalse(SessionContext.isSignedIn(), "session vừa tạo không được bỏ lại active");
            assertEquals(0, successCalls.get(), "không mở giao diện chính sau khi AuthFrame đã đóng");
            assertEquals(List.of(), frame.messages, "không cập nhật giao diện sau dispose");
            assertFalse(callOnEdt(loginButton::isEnabled),
                    "callback sau dispose không được khôi phục/không đụng nút đã đóng");
            assertEquals("Đang xử lý...", callOnEdt(loginButton::getText));
        } finally {
            if (authService.loginRelease != null) {
                authService.loginRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void callbackExceptionIsLoggedAndDoesNotBecomeServiceFailure() throws Exception {
        authService.registerResult = true;
        authService.registerEntered = new CountDownLatch(1);
        authService.registerRelease = new CountDownLatch(1);
        frame = createFrame();

        JButton registerButton = findButton(frame, "Tạo tài khoản");
        runOnEdt(findButton(frame, "Chưa có tài khoản? Đăng ký ngay")::doClick);
        runOnEdt(() -> {
            findTextField(frame, "Tên đăng nhập (chữ cái, số)").setText("carol");
            findTextField(frame, "Họ và tên").setText("Carol Nguyen");
            findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)").setText("carol@student.edu.vn");
            findPasswordField(frame, 1).setText("password123");
            findPasswordField(frame, 2).setText("password123");
        });
        runOnEdt(() -> frame.throwOnNextMessage = true);

        try {
            runOnEdt(registerButton::doClick);
            assertTrue(authService.registerEntered.await(10, TimeUnit.SECONDS));
            assertFalse(callOnEdt(registerButton::isEnabled));

            authService.registerRelease.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!callOnEdt(registerButton::isEnabled)) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("nút không được khôi phục sau lỗi callback UI");
                }
                Thread.sleep(5);
            }

            assertEquals(1, authService.registerCalls.get(), "service đã thành công đúng một lần");
            assertEquals(List.of(), frame.messages,
                    "lỗi callback UI không được biến thành thông báo thất bại của service");
            assertEquals("Tạo tài khoản", callOnEdt(registerButton::getText));
            assertCurrentCard(AuthFrame.CARD_REGISTER);
        } finally {
            if (authService.registerRelease != null) {
                authService.registerRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void loginSuccessButMainWindowCreationFailsRevokesCreatedSession() throws Exception {
        authService.loginResult = true;
        authService.simulateSession = true;
        authService.sessionIdOnLogin = 1001L;
        frame = createFrame();

        AtomicInteger callbackCalls = new AtomicInteger();
        CountDownLatch callbackLatch = new CountDownLatch(1);
        runOnEdt(() -> frame.setOnLoginSuccess(() -> {
            callbackCalls.incrementAndGet();
            callbackLatch.countDown();
            throw new RuntimeException("UserMain construction boom");
        }));

        JTextField usernameField = findTextField(frame, "Tên đăng nhập");
        JButton loginButton = findButton(frame, "Đăng nhập");
        runOnEdt(() -> {
            usernameField.setText("alice");
            findPasswordField(frame, 0).setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);

            assertTrue(callbackLatch.await(10, TimeUnit.SECONDS), "callback mở cửa sổ chính phải được thử đúng một lần");
            assertTrue(frame.messageLatch.await(10, TimeUnit.SECONDS));
            assertTrue(authService.logoutLatch.await(10, TimeUnit.SECONDS),
                    "session vừa tạo phải được thu hồi khi mở cửa sổ chính thất bại");
            runOnEdt(() -> { });

            assertEquals(1, callbackCalls.get());
            assertEquals(List.of(1001L), authService.revokedSessions,
                    "phải thu hồi đúng sessionId đã capture, không dựa vào SessionContext lúc muộn");
            assertFalse(SessionContext.isSignedIn(), "session không được bỏ lại active");
            assertFalse(SessionContext.isOperational());
            assertEquals(List.of("Không thể đăng nhập lúc này. Vui lòng thử lại sau."), frame.messages,
                    "phải báo lỗi hệ thống chung, không báo sai mật khẩu");
            assertFalse(callOnEdt(() -> isDisposed(frame)),
                    "AuthFrame phải còn sống để người dùng thử lại, không dispose khi mở main thất bại");
            assertCurrentCard(AuthFrame.CARD_LOGIN);
            assertTrue(callOnEdt(loginButton::isEnabled), "nút phải bật lại để thử đăng nhập lại");
        } finally {
            disposeFrame();
        }
    }

    @Test
    void cleanupAfterDisposedFrameDoesNotLogoutDifferentSession() throws Exception {
        authService.loginResult = true;
        authService.simulateSession = true;
        authService.sessionIdOnLogin = 1001L;
        authService.loginEntered = new CountDownLatch(1);
        authService.loginRelease = new CountDownLatch(1);
        authService.logoutEntered = new CountDownLatch(1);
        authService.logoutRelease = new CountDownLatch(1);
        frame = createFrame();

        AtomicInteger callbackCalls = new AtomicInteger();
        runOnEdt(() -> frame.setOnLoginSuccess(callbackCalls::incrementAndGet));

        JTextField usernameField = findTextField(frame, "Tên đăng nhập");
        JButton loginButton = findButton(frame, "Đăng nhập");
        runOnEdt(() -> {
            usernameField.setText("alice");
            findPasswordField(frame, 0).setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);
            assertTrue(authService.loginEntered.await(10, TimeUnit.SECONDS));
            assertEquals(1001L, SessionContext.currentSessionId());

            runOnEdt(frame::dispose);
            authService.loginRelease.countDown();

            assertTrue(authService.logoutEntered.await(10, TimeUnit.SECONDS),
                    "cleanup phải bắt đầu với sessionId đã capture (1001)");

            // Phiên mới xuất hiện trong lúc cleanup đang chạy nền.
            SessionContext.signIn(7, "alice", 2002L);
            authService.logoutRelease.countDown();

            assertTrue(authService.logoutLatch.await(10, TimeUnit.SECONDS));
            runOnEdt(() -> { });

            assertEquals(List.of(1001L), authService.revokedSessions,
                    "chỉ thu hồi đúng session cũ đã capture");
            assertEquals(2002L, SessionContext.currentSessionId(),
                    "cleanup phiên cũ không được đăng xuất phiên mới");
            assertTrue(SessionContext.isSignedIn());
            assertTrue(SessionContext.isOperational());
            assertEquals(0, callbackCalls.get());
            assertEquals(List.of(), frame.messages);
        } finally {
            if (authService.loginRelease != null) {
                authService.loginRelease.countDown();
            }
            if (authService.logoutRelease != null) {
                authService.logoutRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void loginRunningBlocksRegisterSubmitButAllowsNavigation() throws Exception {
        authService.loginResult = false;
        authService.loginEntered = new CountDownLatch(1);
        authService.loginRelease = new CountDownLatch(1);
        authService.registerResult = true;
        frame = createFrame();

        JTextField loginUsernameField = findTextField(frame, "Tên đăng nhập");
        JTextField registerUsernameField = findTextField(frame, "Tên đăng nhập (chữ cái, số)");
        JButton loginButton = findButton(frame, "Đăng nhập");
        JButton registerButton = findButton(frame, "Tạo tài khoản");
        JButton goRegisterButton = findButton(frame, "Chưa có tài khoản? Đăng ký ngay");
        runOnEdt(() -> {
            loginUsernameField.setText("alice");
            findPasswordField(frame, 0).setText("secret");
        });

        try {
            runOnEdt(loginButton::doClick);
            assertTrue(authService.loginEntered.await(10, TimeUnit.SECONDS));

            runOnEdt(goRegisterButton::doClick);
            assertCurrentCard(AuthFrame.CARD_REGISTER);
            runOnEdt(() -> {
                registerUsernameField.setText("bob_reg");
                findTextField(frame, "Họ và tên").setText("Bob Reg");
                findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)").setText("bob@student.edu.vn");
                findPasswordField(frame, 1).setText("password123");
                findPasswordField(frame, 2).setText("password123");
            });

            runOnEdt(registerButton::doClick);
            assertEquals(0, authService.registerCalls.get(),
                    "Register không được gọi service khi Login đang chạy");
            assertEquals(List.of("Đang xử lý yêu cầu trước đó. Vui lòng chờ hoàn thành."), frame.messages);

            authService.loginRelease.countDown();
            waitForPending(AuthFrame.CARD_LOGIN);
            assertCurrentCard(AuthFrame.CARD_REGISTER);
            assertTrue(callOnEdt(loginButton::isEnabled));

            // Sau khi request trước kết thúc, submit thao tác mới hoạt động bình thường.
            runOnEdt(() -> {
                registerUsernameField.setText("bob_reg");
                findTextField(frame, "Họ và tên").setText("Bob Reg");
                findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)").setText("bob@student.edu.vn");
                findPasswordField(frame, 1).setText("password123");
                findPasswordField(frame, 2).setText("password123");
            });
            runOnEdt(registerButton::doClick);
            waitForMessageCount(2);
            runOnEdt(() -> { });

            assertEquals(1, authService.registerCalls.get());
            assertEquals(List.of("Đang xử lý yêu cầu trước đó. Vui lòng chờ hoàn thành.",
                    "Đăng ký thành công! Vui lòng đăng nhập.",
                    "Tên đăng nhập hoặc mật khẩu không hợp lệ!"), frame.messages);
            assertCurrentCard(AuthFrame.CARD_LOGIN);
        } finally {
            if (authService.loginRelease != null) {
                authService.loginRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void registerRunningBlocksLoginSubmitButAllowsNavigation() throws Exception {
        authService.registerResult = true;
        authService.registerEntered = new CountDownLatch(1);
        authService.registerRelease = new CountDownLatch(1);
        authService.loginResult = false;
        frame = createFrame();

        JTextField registerUsernameField = findTextField(frame, "Tên đăng nhập (chữ cái, số)");
        JTextField loginUsernameField = findTextField(frame, "Tên đăng nhập");
        JButton registerButton = findButton(frame, "Tạo tài khoản");
        JButton loginButton = findButton(frame, "Đăng nhập");
        JButton goRegisterButton = findButton(frame, "Chưa có tài khoản? Đăng ký ngay");
        JButton backToLoginButton = findButton(frame, "Đã có tài khoản? Quay lại Đăng nhập");

        runOnEdt(goRegisterButton::doClick);
        runOnEdt(() -> {
            registerUsernameField.setText("carol");
            findTextField(frame, "Họ và tên").setText("Carol Nguyen");
            findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)").setText("carol@student.edu.vn");
            findPasswordField(frame, 1).setText("password123");
            findPasswordField(frame, 2).setText("password123");
        });

        try {
            runOnEdt(registerButton::doClick);
            assertTrue(authService.registerEntered.await(10, TimeUnit.SECONDS));

            runOnEdt(backToLoginButton::doClick);
            assertCurrentCard(AuthFrame.CARD_LOGIN);
            runOnEdt(() -> {
                loginUsernameField.setText("alice");
                findPasswordField(frame, 0).setText("secret");
            });

            runOnEdt(loginButton::doClick);
            assertEquals(0, authService.loginCalls.get(),
                    "Login không được gọi service khi Register đang chạy");
            assertEquals(List.of("Đang xử lý yêu cầu trước đó. Vui lòng chờ hoàn thành."), frame.messages);

            authService.registerRelease.countDown();
            waitForPending(AuthFrame.CARD_REGISTER);
            assertCurrentCard(AuthFrame.CARD_LOGIN);
            assertTrue(callOnEdt(registerButton::isEnabled));

            runOnEdt(goRegisterButton::doClick);
            assertCurrentCard(AuthFrame.CARD_REGISTER);
            assertEquals(List.of("Đang xử lý yêu cầu trước đó. Vui lòng chờ hoàn thành.",
                    "Đăng ký thành công! Vui lòng đăng nhập."), frame.messages);

            runOnEdt(backToLoginButton::doClick);
            runOnEdt(loginButton::doClick);
            waitForMessageCount(3);
            runOnEdt(() -> { });

            assertEquals(1, authService.loginCalls.get(),
                    "sau khi Register kết thúc, Login submit lại bình thường");
            assertEquals("Tên đăng nhập hoặc mật khẩu không hợp lệ!", frame.messages.get(2));
        } finally {
            if (authService.registerRelease != null) {
                authService.registerRelease.countDown();
            }
            disposeFrame();
        }
    }

    @Test
    void registerMismatchAndShortPasswordDoNotCallService() throws Exception {
        frame = createFrame();

        JTextField usernameField = findTextField(frame, "Tên đăng nhập (chữ cái, số)");
        JTextField fullNameField = findTextField(frame, "Họ và tên");
        JTextField emailField = findTextField(frame, "Email sinh viên (nhận mã / mật khẩu)");
        JPasswordField passwordField = findPasswordField(frame, 1);
        JPasswordField confirmPasswordField = findPasswordField(frame, 2);
        JButton registerButton = findButton(frame, "Tạo tài khoản");
        runOnEdt(findButton(frame, "Chưa có tài khoản? Đăng ký ngay")::doClick);
        runOnEdt(() -> {
            usernameField.setText("alice");
            fullNameField.setText("Alice Nguyen");
            emailField.setText("alice@student.edu.vn");
            passwordField.setText("password123");
            confirmPasswordField.setText("password999");
        });

        try {
            runOnEdt(registerButton::doClick);

            assertEquals(List.of("Mật khẩu nhập lại không khớp."), frame.messages);
            assertEquals(0, authService.registerCalls.get(),
                    "mật khẩu không khớp không được gọi Service");
            assertTrue(callOnEdt(registerButton::isEnabled));
            assertEquals("alice", callOnEdt(usernameField::getText), "không được mất dữ liệu form khi validate lỗi");
            assertEquals("password123", callOnEdt(() -> new String(passwordField.getPassword())));

            runOnEdt(() -> {
                passwordField.setText("abc1234");
                confirmPasswordField.setText("abc1234");
            });
            runOnEdt(registerButton::doClick);

            assertEquals(List.of("Mật khẩu nhập lại không khớp.", "Mật khẩu phải có ít nhất 8 ký tự."),
                    frame.messages);
            assertEquals(0, authService.registerCalls.get(),
                    "mật khẩu dưới 8 ký tự không được gọi Service");

            runOnEdt(() -> {
                passwordField.setText("a".repeat(73));
                confirmPasswordField.setText("a".repeat(73));
            });
            runOnEdt(registerButton::doClick);

            assertEquals(3, frame.messages.size());
            assertEquals("Mật khẩu quá dài. Vui lòng nhập mật khẩu tối đa 72 bytes.", frame.messages.get(2));
            assertEquals(0, authService.registerCalls.get(),
                    "mật khẩu vượt 72 byte UTF-8 không được gọi Service");
        } finally {
            disposeFrame();
        }
    }

    @Test
    void resetMismatchAndShortPasswordDoNotCallService() throws Exception {
        frame = createFrame();

        JTextField tokenField = findTextField(frame, "Mã xác minh trong email");
        JPasswordField newPasswordField = findPasswordField(frame, 3);
        JPasswordField confirmNewPasswordField = findPasswordField(frame, 4);
        JButton confirmButton = findButton(frame, "Đặt lại mật khẩu");
        runOnEdt(findButton(frame, "Quên mật khẩu?")::doClick);
        runOnEdt(() -> {
            tokenField.setText("123456");
            newPasswordField.setText("newPassword123");
            confirmNewPasswordField.setText("newPassword999");
        });

        try {
            runOnEdt(confirmButton::doClick);

            assertEquals(List.of("Mật khẩu mới nhập lại không khớp."), frame.messages);
            assertEquals(0, authService.confirmCalls.get(),
                    "mật khẩu mới không khớp không được gọi Service");
            assertEquals("123456", callOnEdt(tokenField::getText), "không được mất dữ liệu form khi validate lỗi");
            assertTrue(callOnEdt(confirmButton::isEnabled));

            runOnEdt(() -> {
                newPasswordField.setText("abc1234");
                confirmNewPasswordField.setText("abc1234");
            });
            runOnEdt(confirmButton::doClick);

            assertEquals(List.of("Mật khẩu mới nhập lại không khớp.", "Mật khẩu mới phải có ít nhất 8 ký tự."),
                    frame.messages);
            assertEquals(0, authService.confirmCalls.get(),
                    "mật khẩu mới dưới 8 ký tự không được gọi Service");

            runOnEdt(() -> {
                newPasswordField.setText("a".repeat(73));
                confirmNewPasswordField.setText("a".repeat(73));
            });
            runOnEdt(confirmButton::doClick);

            assertEquals(3, frame.messages.size());
            assertEquals("Mật khẩu mới quá dài. Vui lòng nhập mật khẩu tối đa 72 bytes.", frame.messages.get(2));
            assertEquals(0, authService.confirmCalls.get(),
                    "mật khẩu mới vượt 72 byte UTF-8 không được gọi Service");
        } finally {
            disposeFrame();
        }
    }

    @Test
    void requestResetWithInvalidEmailDoesNotCallService() throws Exception {
        frame = createFrame();

        JTextField emailField = findTextField(frame, "Địa chỉ email của bạn");
        JButton sendButton = findButton(frame, "Gửi mã xác minh");
        runOnEdt(findButton(frame, "Quên mật khẩu?")::doClick);
        runOnEdt(() -> emailField.setText("alice-at-example.com"));

        try {
            runOnEdt(sendButton::doClick);

            assertEquals(List.of("Email không hợp lệ."), frame.messages);
            assertEquals(0, authService.requestCalls.get(), "email sai định dạng không được gọi Service");
            assertEquals("alice-at-example.com", callOnEdt(emailField::getText));
            assertTrue(callOnEdt(sendButton::isEnabled));
        } finally {
            disposeFrame();
        }
    }

    // ---------------------------------------------------------------- helpers

    private RecordingAuthFrame createFrame() throws Exception {
        return callOnEdt(() -> new RecordingAuthFrame(authService));
    }

    private static String currentCardOnEdt(RecordingAuthFrame target) {
        try {
            Field field = AuthFrame.class.getDeclaredField("currentCard");
            field.setAccessible(true);
            return (String) field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean hasPendingOnEdt(RecordingAuthFrame target, String card) {
        try {
            Field field = AuthFrame.class.getDeclaredField("pendingMessages");
            field.setAccessible(true);
            return ((Map<?, ?>) field.get(target)).containsKey(card);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean isDisposed(RecordingAuthFrame target) {
        try {
            Field field = AuthFrame.class.getDeclaredField("disposed");
            field.setAccessible(true);
            return field.getBoolean(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void assertCurrentCard(String expected) throws Exception {
        assertEquals(expected, callOnEdt(() -> currentCardOnEdt(frame)));
    }

    /**
     * Chờ callback nền cất thông điệp vào pending. Mỗi lần kiểm tra đều chạy
     * trên EDT (queue FIFO sau done()), nên khi thấy pending thì callback đã
     * xử lý xong — không dựa vào sleep đơn thuần.
     */
    private void waitForMessageCount(int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (frame.messages.size() < expected) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Thông báo thứ " + expected + " không xuất hiện");
            }
            Thread.sleep(5);
        }
    }

    private void waitForPending(String card) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!callOnEdt(() -> hasPendingOnEdt(frame, card))) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Thông điệp chờ cho card " + card + " không xuất hiện");
            }
            Thread.sleep(5);
        }
    }

    private void disposeFrame() throws Exception {
        if (frame != null) {
            runOnEdt(frame::dispose);
        }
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

    private static List<Component> collect(Component root) {
        List<Component> components = new CopyOnWriteArrayList<>();
        collectInto(root, components);
        return components;
    }

    private static void collectInto(Component component, List<Component> into) {
        into.add(component);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectInto(child, into);
            }
        }
    }

    private static JButton findButton(RecordingAuthFrame target, String text) {
        return collect(target.getContentPane()).stream()
                .filter(JButton.class::isInstance)
                .map(JButton.class::cast)
                .filter(button -> text.equals(button.getText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Không tìm thấy nút: " + text));
    }

    private static JTextField findTextField(RecordingAuthFrame target, String placeholder) {
        return collect(target.getContentPane()).stream()
                .filter(JTextComponent.class::isInstance)
                .map(JTextComponent.class::cast)
                .filter(field -> !(field instanceof JPasswordField))
                .filter(field -> Objects.equals(placeholder,
                        field.getClientProperty("JTextField.placeholderText")))
                .map(field -> (JTextField) field)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Không tìm thấy field: " + placeholder));
    }

    /** Thứ tự duyệt component: mật khẩu đăng nhập, đăng ký, xác nhận đăng ký, mật khẩu mới, xác nhận mật khẩu mới. */
    private static JPasswordField findPasswordField(RecordingAuthFrame target, int index) {
        List<JPasswordField> fields = collect(target.getContentPane()).stream()
                .filter(JPasswordField.class::isInstance)
                .map(JPasswordField.class::cast)
                .toList();
        return fields.get(index);
    }

    private static final class RecordingAuthFrame extends AuthFrame {
        final List<String> messages = new CopyOnWriteArrayList<>();
        final CountDownLatch messageLatch = new CountDownLatch(1);
        final AtomicBoolean messageOnEdt = new AtomicBoolean(false);
        volatile boolean throwOnNextMessage;

        RecordingAuthFrame(AuthService authService) {
            super(authService);
        }

        @Override
        protected void showMessage(String message, String title, int messageType) {
            if (throwOnNextMessage) {
                throwOnNextMessage = false;
                throw new RuntimeException("ui callback boom");
            }
            messages.add(message);
            messageOnEdt.set(SwingUtilities.isEventDispatchThread());
            messageLatch.countDown();
        }
    }

    private static final class FakeAuthService implements AuthService {
        volatile boolean loginResult = true;
        volatile boolean registerResult = true;
        volatile boolean requestResult = true;
        volatile boolean confirmResult = true;
        volatile RuntimeException loginFailure;
        volatile boolean simulateSession;
        volatile long sessionIdOnLogin;
        volatile CountDownLatch logoutEntered;
        volatile CountDownLatch logoutRelease;
        volatile CountDownLatch loginEntered;
        volatile CountDownLatch loginRelease;
        volatile CountDownLatch registerEntered;
        volatile CountDownLatch registerRelease;
        volatile CountDownLatch requestEntered;
        volatile CountDownLatch requestRelease;
        volatile CountDownLatch confirmEntered;
        volatile CountDownLatch confirmRelease;

        final AtomicInteger loginCalls = new AtomicInteger();
        final AtomicBoolean loginOnEdt = new AtomicBoolean(true);
        final AtomicReference<String> loginUsername = new AtomicReference<>();
        final AtomicInteger registerCalls = new AtomicInteger();
        final AtomicBoolean registerOnEdt = new AtomicBoolean(true);
        final AtomicReference<LocalDate> registerDateOfBirth = new AtomicReference<>();
        final AtomicInteger requestCalls = new AtomicInteger();
        final AtomicBoolean requestOnEdt = new AtomicBoolean(true);
        final AtomicReference<String> requestEmail = new AtomicReference<>();
        final AtomicInteger confirmCalls = new AtomicInteger();
        final AtomicBoolean confirmOnEdt = new AtomicBoolean(true);
        final AtomicReference<String> confirmToken = new AtomicReference<>();
        final AtomicInteger logoutCalls = new AtomicInteger();
        final CountDownLatch logoutLatch = new CountDownLatch(1);
        final List<Long> revokedSessions = new CopyOnWriteArrayList<>();

        private static void awaitRelease(CountDownLatch entered, CountDownLatch release) {
            if (entered != null) {
                entered.countDown();
            }
            if (release != null) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
            }
        }

        @Override
        public boolean login(String username, String password) {
            loginCalls.incrementAndGet();
            loginUsername.set(username);
            loginOnEdt.set(SwingUtilities.isEventDispatchThread());
            if (simulateSession) {
                // Mô phỏng AuthServiceImpl: tạo phiên và đặt vào SessionContext trước khi trả lời.
                SessionContext.signIn(7, username, sessionIdOnLogin);
            }
            awaitRelease(loginEntered, loginRelease);
            if (loginFailure != null) {
                throw loginFailure;
            }
            return loginResult;
        }

        @Override
        public boolean register(String username, String password, String fullName, String email,
                                String address, LocalDate dateOfBirth, GenderType gender) {
            registerCalls.incrementAndGet();
            registerOnEdt.set(SwingUtilities.isEventDispatchThread());
            registerDateOfBirth.set(dateOfBirth);
            awaitRelease(registerEntered, registerRelease);
            return registerResult;
        }

        @Override
        public boolean requestPasswordReset(String email) {
            requestCalls.incrementAndGet();
            requestEmail.set(email);
            requestOnEdt.set(SwingUtilities.isEventDispatchThread());
            awaitRelease(requestEntered, requestRelease);
            return requestResult;
        }

        @Override
        public boolean confirmPasswordReset(String token, String newPassword) {
            confirmCalls.incrementAndGet();
            confirmToken.set(token);
            confirmOnEdt.set(SwingUtilities.isEventDispatchThread());
            awaitRelease(confirmEntered, confirmRelease);
            return confirmResult;
        }

        @Override
        public boolean changePassword(String username, String oldPassword, String newPassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean changePassword(String username, String oldPassword, String newPassword,
                                      long currentSessionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public LogoutResult logout() {
            logoutCalls.incrementAndGet();
            revokedSessions.add(SessionContext.currentSessionId());
            SessionContext.signOut();
            logoutLatch.countDown();
            return LogoutResult.SUCCESS;
        }

        @Override
        public LogoutResult logout(long sessionId) {
            logoutCalls.incrementAndGet();
            revokedSessions.add(sessionId);
            if (logoutRelease == null) {
                // Giống AuthServiceImpl: chỉ đăng xuất cục bộ nếu vẫn là phiên hiện tại.
                if (SessionContext.currentSessionId() == sessionId) {
                    SessionContext.signOut();
                }
                logoutLatch.countDown();
            } else {
                // Nhánh dùng để chặn cleanup giữa chừng trong test race với phiên mới.
                if (logoutEntered != null) {
                    logoutEntered.countDown();
                }
                try {
                    logoutRelease.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                if (SessionContext.currentSessionId() == sessionId) {
                    SessionContext.signOut();
                }
                logoutLatch.countDown();
            }
            return LogoutResult.SUCCESS;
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
