package edu.hcmus.chat.user.ui;

import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;

/**
 * Standalone runner to test CreateGroupDialog and capture report screenshots.
 * Owner: Member B (User subsystem).
 */
public class CreateGroupDialogDemo {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            JFrame owner = new JFrame("Demo Chủ thể");
            owner.setSize(600, 400);
            owner.setLocationRelativeTo(null);
            owner.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

            CreateGroupDialog dialog = new CreateGroupDialog(owner);
            dialog.setVisible(true);
        });
    }
}
