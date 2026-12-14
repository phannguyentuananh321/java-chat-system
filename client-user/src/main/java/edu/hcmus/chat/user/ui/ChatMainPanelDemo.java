package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;
import edu.hcmus.chat.user.session.SessionContext;

import javax.swing.*;

/**
 * Runner chạy độc lập cho ChatMainPanel để kiểm thử và chụp ảnh màn hình nộp báo cáo.
 * Kích thước chuẩn: 1000 x 650.
 * Người phụ trách: Thành viên B (Người dùng).
 */
public class ChatMainPanelDemo {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            // Demo không qua màn hình đăng nhập: đặt phiên của tài khoản mẫu
            // `nguyenvana` (user_id = 2 trong seed_data.sql) như sau đăng nhập.
            SessionContext.signIn(2, "nguyenvana", 2L);

            JFrame frame = new JFrame("Demo - Khung chat chính (Người dùng)");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setSize(1000, 650);
            frame.setLocationRelativeTo(null);

            frame.setContentPane(new ChatMainPanel());
            frame.setVisible(true);
        });
    }
}
