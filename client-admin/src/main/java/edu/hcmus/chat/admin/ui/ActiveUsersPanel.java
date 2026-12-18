package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.dao.CountComparison;
import edu.hcmus.chat.admin.dao.UserSortOrder;
import edu.hcmus.chat.admin.model.UserActivityRecord;
import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.admin.service.StatisticsService;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.LocalDate;
import java.util.List;

/**
 * Tab: users active inside a time range, with three activity numbers each:
 * times the app was opened, people chatted with, groups chatted in (admin requirement 8).
 * The range starts as "this year so far".
 *
 * Owner: Member A (admin).
 */
public class ActiveUsersPanel extends JPanel {

    private static final String[] COLUMNS = {
            "Tên đăng nhập", "Họ và tên", "Ngày tạo", "Mở ứng dụng", "Chat với (người)", "Chat nhóm"
    };

    private final StatisticsService statisticsService;

    private DefaultTableModel activityTableModel;
    private JTextField fromField;
    private JTextField toField;
    private JTextField searchField;
    private JComboBox<String> compareComboBox;
    private JTextField countField;
    private JComboBox<String> sortComboBox;
    private JLabel countLabel;

    public ActiveUsersPanel(StatisticsService statisticsService) {
        this.statisticsService = statisticsService;
        initUI();
        loadData();
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 12));
        setBackground(Theme.BG_SURFACE);
        setBorder(Theme.createCardBorder(12));

        add(createFilterRows(), BorderLayout.NORTH);

        activityTableModel = AdminUi.createReadOnlyModel(COLUMNS);
        JTable table = AdminUi.createTable(activityTableModel);
        AdminUi.setColumnWidths(table, 110, 140, 90, 90, 110, 80);
        add(AdminUi.createTableScrollPane(table), BorderLayout.CENTER);

        countLabel = AdminUi.createCountLabel();
        add(countLabel, BorderLayout.SOUTH);
    }

    /**
     * Too many controls for one line, so the filter is split in two rows:
     * time range + name on top, activity count + sort below.
     * The "=, <, >" filter compares the number of app opens; leave it empty to see everyone.
     */
    private JPanel createFilterRows() {
        LocalDate today = LocalDate.now();
        fromField = AdminUi.createDateField(today.withDayOfYear(1));
        toField = AdminUi.createDateField(today);
        searchField = AdminUi.createTextField("Họ tên hoặc tên đăng nhập", 14);
        compareComboBox = AdminUi.createCompareComboBox();
        countField = AdminUi.createTextField("Số", 4);
        sortComboBox = AdminUi.createComboBox("Họ tên (A-Z)", "Ngày tạo (mới nhất)");
        JButton filterButton = Theme.createPrimaryButton("Lọc");

        fromField.addActionListener(e -> loadData());
        toField.addActionListener(e -> loadData());
        searchField.addActionListener(e -> loadData());
        countField.addActionListener(e -> loadData());
        sortComboBox.addActionListener(e -> loadData());
        filterButton.addActionListener(e -> loadData());

        JPanel rows = new JPanel(new GridLayout(2, 1, 0, 8));
        rows.setOpaque(false);

        JPanel rangeRow = AdminUi.createFilterBar();
        rangeRow.add(AdminUi.createLabel("Từ"));
        rangeRow.add(fromField);
        rangeRow.add(AdminUi.createLabel("Đến"));
        rangeRow.add(toField);
        rangeRow.add(searchField);

        JPanel countRow = AdminUi.createFilterBar();
        countRow.add(AdminUi.createLabel("Số lần mở ứng dụng"));
        countRow.add(compareComboBox);
        countRow.add(countField);
        countRow.add(AdminUi.createLabel("Sắp xếp"));
        countRow.add(sortComboBox);
        countRow.add(filterButton);

        rows.add(rangeRow);
        rows.add(countRow);
        return rows;
    }

    private void loadData() {
        // The picker lists "=", "<", ">" in the same order as CountComparison
        CountComparison comparison = CountComparison.values()[compareComboBox.getSelectedIndex()];
        UserSortOrder sortOrder = sortComboBox.getSelectedIndex() == 1
                ? UserSortOrder.CREATED_NEWEST
                : UserSortOrder.FULL_NAME;

        List<UserActivityRecord> rows;
        try {
            rows = statisticsService.getUserActivity(fromField.getText(), toField.getText(), searchField.getText(),
                    comparison, countField.getText(), sortOrder);
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
            return;
        }

        activityTableModel.setRowCount(0);
        for (UserActivityRecord row : rows) {
            activityTableModel.addRow(new Object[]{
                    row.username(),
                    row.fullName(),
                    AdminFormat.date(row.createdAt()),
                    row.appOpens(),
                    row.chattedWithUsers(),
                    row.chattedInGroups()
            });
        }
        countLabel.setText(rows.size() + " người dùng hoạt động");
    }
}
