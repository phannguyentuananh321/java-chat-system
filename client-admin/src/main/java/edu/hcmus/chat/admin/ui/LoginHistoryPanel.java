package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.model.LoginRecord;
import edu.hcmus.chat.admin.service.LoginHistoryService;
import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;

/**
 * Screen: every login of every user, newest first (admin requirement 2).
 * Columns are the three the requirement asks for: time, username, full name.
 * The date range and name filter are optional extras; empty means "all".
 *
 * Owner: Member A (admin).
 */
public class LoginHistoryPanel extends JPanel {

    private static final String[] COLUMNS = {"Thời gian đăng nhập", "Tên đăng nhập", "Họ và tên"};

    private final LoginHistoryService loginHistoryService;

    private DefaultTableModel loginTableModel;
    private JTextField fromField;
    private JTextField toField;
    private JTextField searchField;
    private JLabel countLabel;

    public LoginHistoryPanel() {
        this(new LoginHistoryService());
    }

    public LoginHistoryPanel(LoginHistoryService loginHistoryService) {
        this.loginHistoryService = loginHistoryService;
        initUI();
        loadData();
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 15));
        setBackground(Theme.BG_MAIN);
        setBorder(Theme.createPadding(20, 20, 20, 20));

        add(AdminUi.createPageHeader("LỊCH SỬ ĐĂNG NHẬP",
                "Danh sách các lần đăng nhập theo thứ tự thời gian, mới nhất ở trên"), BorderLayout.NORTH);

        JPanel card = AdminUi.createCard();
        card.add(createFilterBar(), BorderLayout.NORTH);

        loginTableModel = AdminUi.createReadOnlyModel(COLUMNS);
        JTable table = AdminUi.createTable(loginTableModel);
        card.add(AdminUi.createTableScrollPane(table), BorderLayout.CENTER);

        countLabel = AdminUi.createCountLabel();
        card.add(countLabel, BorderLayout.SOUTH);

        add(card, BorderLayout.CENTER);
    }

    /**
     * "Lọc" or Enter in any field reloads the table.
     */
    private JPanel createFilterBar() {
        JPanel bar = AdminUi.createFilterBar();
        fromField = AdminUi.createDateField();
        toField = AdminUi.createDateField();
        searchField = AdminUi.createTextField("Họ tên hoặc tên đăng nhập", 14);
        JButton filterButton = Theme.createPrimaryButton("Lọc");

        fromField.addActionListener(e -> loadData());
        toField.addActionListener(e -> loadData());
        searchField.addActionListener(e -> loadData());
        filterButton.addActionListener(e -> loadData());

        bar.add(AdminUi.createLabel("Từ ngày"));
        bar.add(fromField);
        bar.add(AdminUi.createLabel("Đến ngày"));
        bar.add(toField);
        bar.add(searchField);
        bar.add(filterButton);
        return bar;
    }

    private void loadData() {
        List<LoginRecord> logins;
        try {
            logins = loginHistoryService.getLogins(fromField.getText(), toField.getText(), searchField.getText());
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
            return;
        }

        loginTableModel.setRowCount(0);
        for (LoginRecord login : logins) {
            loginTableModel.addRow(new Object[]{
                    AdminFormat.dateTime(login.loginAt()),
                    login.username(),
                    login.fullName()
            });
        }
        countLabel.setText(logins.size() + " lần đăng nhập");
    }
}
