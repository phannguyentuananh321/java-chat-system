package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.session.SessionContext;

import javax.swing.*;

/**
 * Standalone runner for FriendManagementPanel.
 * Standard 1000x650 size for testing and report screenshots.
 * Owner: Member B (User subsystem).
 */
public class FriendManagementPanelDemo {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            // The demo bypasses the login screen: establish the sample account's session
            // `nguyenvana` (user_id = 2 in seed_data.sql) as if just logged in.
            SessionContext.signIn(2, "nguyenvana", 2L);

            JFrame frame = new JFrame("Demo - Quản lý bạn bè & Lời mời kết bạn (Người dùng)");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setSize(1000, 650);
            frame.setLocationRelativeTo(null);

            frame.setContentPane(new FriendManagementPanel());
            frame.setVisible(true);
        });
    }
}
