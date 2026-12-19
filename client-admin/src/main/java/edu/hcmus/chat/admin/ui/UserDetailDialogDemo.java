package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.dao.UserSortOrder;
import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.admin.service.UserService;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import java.util.List;

/**
 * Standalone runner for UserDetailDialog, used to check the layout and take report screenshots.
 * The dialog has no owner window here, so closing it ends the program.
 * Needs config.properties and the database, same as the real app; it opens the
 * dialog for the first user in the list.
 *
 * Owner: Member A (admin).
 */
public class UserDetailDialogDemo {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            UserService userService = new UserService();
            try {
                List<User> users = userService.getUsers(null, null, UserSortOrder.FULL_NAME);
                if (users.isEmpty()) {
                    JOptionPane.showMessageDialog(null, "Chưa có người dùng nào trong cơ sở dữ liệu.");
                    return;
                }
                new UserDetailDialog(null, userService, users.get(0), UserDetailDialog.TAB_LOGIN_HISTORY)
                        .setVisible(true);
            } catch (ServiceException e) {
                AdminUi.showError(null, e);
            }
        });
    }
}
