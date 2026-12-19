package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.dao.UserSortOrder;
import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.admin.service.StatisticsService;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.LocalDate;
import java.util.List;

/**
 * Tab: users who registered inside a time range (admin requirement 5).
 * The range starts as "this year so far", so the tab is not empty when opened.
 *
 * Owner: Member A (admin).
 */
public class NewUsersPanel extends JPanel {

    private static final String[] COLUMNS = {"Tên đăng nhập", "Họ và tên", "Email", "Ngày đăng ký"};

    private final StatisticsService statisticsService;

    private DefaultTableModel userTableModel;
    private JTextField fromField;
    private JTextField toField;
    private JTextField searchField;
    private JComboBox<String> sortComboBox;
    private JLabel countLabel;

    public NewUsersPanel(StatisticsService statisticsService) {
        this.statisticsService = statisticsService;
        initUI();
        loadData();
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 12));
        setBackground(Theme.BG_SURFACE);
        setBorder(Theme.createCardBorder(12));

        LocalDate today = LocalDate.now();
        fromField = AdminUi.createDateField(today.withDayOfYear(1));
        toField = AdminUi.createDateField(today);
        searchField = AdminUi.createTextField("Họ tên hoặc tên đăng nhập", 14);
        sortComboBox = AdminUi.createComboBox("Ngày đăng ký (mới nhất)", "Họ tên (A-Z)");
        JButton filterButton = Theme.createPrimaryButton("Lọc");

        fromField.addActionListener(e -> loadData());
        toField.addActionListener(e -> loadData());
        searchField.addActionListener(e -> loadData());
        sortComboBox.addActionListener(e -> loadData());
        filterButton.addActionListener(e -> loadData());

        JPanel filterBar = AdminUi.createFilterBar();
        filterBar.add(AdminUi.createLabel("Từ"));
        filterBar.add(fromField);
        filterBar.add(AdminUi.createLabel("Đến"));
        filterBar.add(toField);
        filterBar.add(searchField);
        filterBar.add(AdminUi.createLabel("Sắp xếp"));
        filterBar.add(sortComboBox);
        filterBar.add(filterButton);
        add(filterBar, BorderLayout.NORTH);

        userTableModel = AdminUi.createReadOnlyModel(COLUMNS);
        add(AdminUi.createTableScrollPane(AdminUi.createTable(userTableModel)), BorderLayout.CENTER);

        countLabel = AdminUi.createCountLabel();
        add(countLabel, BorderLayout.SOUTH);
    }

    private void loadData() {
        UserSortOrder sortOrder = sortComboBox.getSelectedIndex() == 1
                ? UserSortOrder.FULL_NAME
                : UserSortOrder.CREATED_NEWEST;
        List<User> users;
        try {
            users = statisticsService.getNewUsers(fromField.getText(), toField.getText(),
                    searchField.getText(), sortOrder);
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
            return;
        }

        userTableModel.setRowCount(0);
        for (User user : users) {
            userTableModel.addRow(new Object[]{
                    user.username(),
                    user.fullName(),
                    user.email(),
                    AdminFormat.date(user.createdAt())
            });
        }
        countLabel.setText(users.size() + " người dùng mới");
    }
}
