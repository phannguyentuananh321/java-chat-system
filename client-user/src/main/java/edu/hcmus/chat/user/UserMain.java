package edu.hcmus.chat.user;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.auth.AuthFrame;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.security.UserKeyHolder;
import edu.hcmus.chat.user.socket.ChatSocketServer;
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
 * Main entry point of the user subsystem (client-user).
 * Flow: start AuthFrame -> successful login -> open the main chat window.
 *
 * <p>When the session expires or stays unverifiable for too long, the SessionMonitor reports
 * back here to close the main window and reopen the login screen.</p>
 *
 * Owner: Member B (User subsystem).
 */
public class UserMain {

    private static final Logger LOGGER = Logger.getLogger(UserMain.class.getName());

    /** Mirrors SocketChatService's default realtime port (env CHAT_SERVER_PORT overrides). */
    static final int DEFAULT_SERVER_PORT = 19090;

    public static void main(String[] args) {
        startEmbeddedChatServerIfEnabled();
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            showAuthFrame();
        });
    }

    static boolean isEmbeddedServerEnabled(String envValue) {
        return !"false".equalsIgnoreCase(envValue == null ? "" : envValue.trim());
    }

    static int resolveServerPort(String rawEnvValue) {
        if (rawEnvValue == null || rawEnvValue.isBlank()) {
            return DEFAULT_SERVER_PORT;
        }
        try {
            int port = Integer.parseInt(rawEnvValue.trim());
            return port >= 1 && port <= 65535 ? port : DEFAULT_SERVER_PORT;
        } catch (NumberFormatException e) {
            return DEFAULT_SERVER_PORT;
        }
    }

    /**
     * Opens the realtime socket server inside this client process when its
     * port is free, so launching two client windows on one machine yields
     * instant push without a separate server terminal. If the port is already
     * owned (standalone ChatServerMain, or another client that started the
     * embedded server), this client simply connects to that server. Disable
     * with CHAT_EMBEDDED_SERVER=false. Failure here is never fatal: clients
     * fall back to direct JDBC without realtime push.
     */
    private static void startEmbeddedChatServerIfEnabled() {
        if (!isEmbeddedServerEnabled(System.getenv("CHAT_EMBEDDED_SERVER"))) {
            return;
        }
        int port = resolveServerPort(System.getenv("CHAT_SERVER_PORT"));
        try {
            ChatSocketServer server = new ChatSocketServer(new ChatDaoImplement(), port);
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(server::close, "embedded-chat-server"));
            LOGGER.info("Realtime chat server (nhúng) đang lắng nghe tại cổng " + server.port()
                    + "; tắt bằng CHAT_EMBEDDED_SERVER=false");
        } catch (Exception e) {
            LOGGER.info("Không mở server nhúng tại cổng " + port + " (" + e.getMessage()
                    + "); sẽ kết nối tới server sẵn có nếu đang chạy, ngược lại dùng JDBC trực tiếp.");
        }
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
        // Use CardLayout to manage the subsystem's feature screens
        CardLayout cardLayout = new CardLayout();
        JPanel rootPanel = new JPanel(cardLayout);

        ChatMainPanel chatMainPanel = new ChatMainPanel();
        chatMainPanel.setOnLogoutRequested(() ->
                beginLogout(mainFrame, authService, sessionMonitor, logoutStarted, false));
        rootPanel.add(chatMainPanel, "CARD_CHAT_MAIN");

        // will later be replaced by the project's main frame
        // (including the user header, friend/chat-room lists, switching between chat frame and settings)
        cardLayout.show(rootPanel, "CARD_CHAT_MAIN");

        mainFrame.setContentPane(rootPanel);
        sessionMonitor.start();
        mainFrame.setVisible(true);
    }

    private static void handleSessionEnded(JFrame mainFrame, SessionMonitor.EndReason reason) {
        if (UserServiceFactory.getChatService() instanceof SocketChatService socketChatService) {
            socketChatService.clearConnectionPassword();
        }
        UserKeyHolder.clearAll();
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
     * Runs logout on a background thread; closes the window/exits only after the task completes.
     * {@code logoutStarted} ensures window closing and the Logout menu do not run
     * twice.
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
                // The app is closing: do not open a dialog that would block exit.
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
