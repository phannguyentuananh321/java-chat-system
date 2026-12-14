package edu.hcmus.chat.user;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.auth.AuthFrame;
import edu.hcmus.chat.user.service.AuthService;
import edu.hcmus.chat.user.service.LogoutResult;
import edu.hcmus.chat.user.service.SocketChatService;
import edu.hcmus.chat.user.service.UserServiceFactory;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.session.SessionMonitor;
import edu.hcmus.chat.user.ui.AsyncUi;
import edu.hcmus.chat.user.ui.ChangePasswordDialog;
import edu.hcmus.chat.user.ui.ChatMainPanel;
import edu.hcmus.chat.user.ui.ProfileDialog;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Điểm khởi chạy chính (Main Entrypoint) của phân hệ Người dùng (client-user).
 * Quy trình: Khởi động AuthFrame -> Đăng nhập thành công -> Mở khung giao diện chat chính.
 *
 * <p>Khi phiên hết hạn hoặc không xác minh được quá lâu, SessionMonitor báo
 * về đây để đóng cửa sổ chính và mở lại màn hình đăng nhập.</p>
 *
 * Người phụ trách: Thành viên B (Người dùng).
 */
public class UserMain {

    private static final Logger LOGGER = Logger.getLogger(UserMain.class.getName());

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            showAuthFrame();
        });
    }

    private static void showAuthFrame() {
        AuthFrame authFrame = new AuthFrame();
        authFrame.setOnLoginSuccess(UserMain::openMainWindow);
        authFrame.setVisible(true);
    }

    private static void openMainWindow() {
        AuthService authService = UserServiceFactory.getAuthService();

        JFrame mainFrame = new JFrame("Hệ thống Chat HCMUS - Người dùng");
        mainFrame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        mainFrame.setSize(1000, 650);
        mainFrame.setLocationRelativeTo(null);

        AtomicBoolean logoutStarted = new AtomicBoolean();
        SessionMonitor sessionMonitor = new SessionMonitor(authService,
                reason -> handleSessionEnded(mainFrame, reason));
        sessionMonitor.registerWindow(mainFrame);

        mainFrame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                beginLogout(mainFrame, authService, sessionMonitor, logoutStarted, true);
            }
        });
        mainFrame.setJMenuBar(createMenuBar(mainFrame, authService, sessionMonitor, logoutStarted));

        // Sử dụng CardLayout để quản lý các màn hình chức năng của phân hệ
        CardLayout cardLayout = new CardLayout();
        JPanel rootPanel = new JPanel(cardLayout);

        ChatMainPanel chatMainPanel = new ChatMainPanel();
        rootPanel.add(chatMainPanel, "CARD_CHAT_MAIN");

        // sau này thay bằng khung chính của đồ án
        // (bao gồm Header người dùng, danh sách bạn bè/phòng chat, chuyển đổi giữa khung chat và cài đặt)
        cardLayout.show(rootPanel, "CARD_CHAT_MAIN");

        mainFrame.setContentPane(rootPanel);
        sessionMonitor.start();
        mainFrame.setVisible(true);
    }

    private static JMenuBar createMenuBar(JFrame owner,
                                          AuthService authService,
                                          SessionMonitor sessionMonitor,
                                          AtomicBoolean logoutStarted) {
        JMenuBar menuBar = new JMenuBar();
        JMenu accountMenu = new JMenu("Tài khoản");

        JMenuItem profileItem = new JMenuItem("Hồ sơ cá nhân");
        profileItem.addActionListener(e -> {
            if (requireVerifiedSession(owner)) {
                new ProfileDialog(owner).setVisible(true);
            }
        });
        accountMenu.add(profileItem);

        JMenuItem changePasswordItem = new JMenuItem("Đổi mật khẩu");
        changePasswordItem.addActionListener(e -> {
            if (requireVerifiedSession(owner)) {
                new ChangePasswordDialog(owner, authService).setVisible(true);
            }
        });
        accountMenu.add(changePasswordItem);

        accountMenu.addSeparator();

        JMenuItem logoutItem = new JMenuItem("Đăng xuất");
        logoutItem.addActionListener(e ->
                beginLogout(owner, authService, sessionMonitor, logoutStarted, false));
        accountMenu.add(logoutItem);

        menuBar.add(accountMenu);
        return menuBar;
    }

    private static boolean requireVerifiedSession(JFrame owner) {
        if (SessionContext.isOperational()) {
            return true;
        }
        JOptionPane.showMessageDialog(owner,
                "Phiên đăng nhập đang chờ xác minh. Vui lòng thử lại sau.",
                "Phiên đăng nhập", JOptionPane.WARNING_MESSAGE);
        return false;
    }

    private static void handleSessionEnded(JFrame mainFrame, SessionMonitor.EndReason reason) {
        mainFrame.dispose();
        String message = reason == SessionMonitor.EndReason.UNVERIFIABLE
                ? "Không xác minh được phiên đăng nhập trong thời gian cho phép.\n"
                        + "Vui lòng đăng nhập lại."
                : "Phiên đăng nhập đã hết hạn.\nVui lòng đăng nhập lại.";
        JOptionPane.showMessageDialog(null, message, "Phiên đăng nhập",
                JOptionPane.WARNING_MESSAGE);
        showAuthFrame();
    }

    /**
     * Chạy logout ở luồng nền; chỉ đóng cửa sổ/thoát sau khi tác vụ hoàn tất.
     * {@code logoutStarted} bảo đảm đóng cửa sổ và menu Đăng xuất không chạy
     * hai lần.
     */
    private static void beginLogout(JFrame mainFrame,
                                    AuthService authService,
                                    SessionMonitor sessionMonitor,
                                    AtomicBoolean logoutStarted,
                                    boolean exitAfter) {
        if (!logoutStarted.compareAndSet(false, true)) {
            return;
        }

        sessionMonitor.stop();
        if (UserServiceFactory.getChatService() instanceof SocketChatService socketChatService) {
            socketChatService.clearConnectionPassword();
        }
        setMenuEnabled(mainFrame.getJMenuBar(), false);
        mainFrame.setTitle("Hệ thống Chat HCMUS - Đang đăng xuất...");
        long logoutSessionId = SessionContext.currentSessionId();

        AsyncUi.runAsync(authService::logout,
                result -> finishLogout(mainFrame, result, exitAfter),
                error -> {
                    LOGGER.log(Level.WARNING, "Lỗi khi đăng xuất, xoá phiên cục bộ", error);
                    SessionContext.signOutIfCurrent(logoutSessionId);
                    finishLogout(mainFrame, LogoutResult.LOCAL_SESSION_CLEARED_DB_ERROR, exitAfter);
                });
    }

    private static void finishLogout(JFrame mainFrame, LogoutResult result, boolean exitAfter) {
        if (result == LogoutResult.LOCAL_SESSION_CLEARED_DB_ERROR) {
            if (exitAfter) {
                // Đang đóng ứng dụng: không mở dialog chặn đường thoát.
                LOGGER.warning("Không đóng được phiên trên CSDL khi thoát; "
                        + "phiên cục bộ đã bị xoá.");
            } else {
                JOptionPane.showMessageDialog(mainFrame,
                        "Không đóng được phiên trên CSDL. Phiên cục bộ đã được xoá và "
                                + "phiên trên máy chủ sẽ tự hết hạn.",
                        "Cảnh báo", JOptionPane.WARNING_MESSAGE);
            }
        }
        mainFrame.dispose();
        if (exitAfter) {
            System.exit(0);
        } else {
            showAuthFrame();
        }
    }

    private static void setMenuEnabled(JMenuBar menuBar, boolean enabled) {
        if (menuBar == null) {
            return;
        }
        for (int i = 0; i < menuBar.getMenuCount(); i++) {
            JMenu menu = menuBar.getMenu(i);
            if (menu != null) {
                menu.setEnabled(enabled);
                setMenuItemsEnabled(menu, enabled);
            }
        }
    }

    private static void setMenuItemsEnabled(JMenu menu, boolean enabled) {
        for (Component component : menu.getMenuComponents()) {
            component.setEnabled(enabled);
            if (component instanceof JMenu submenu) {
                setMenuItemsEnabled(submenu, enabled);
            }
        }
    }
}
