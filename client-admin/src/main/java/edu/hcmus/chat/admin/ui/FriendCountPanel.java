package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.dao.CountComparison;
import edu.hcmus.chat.admin.dao.UserSortOrder;
import edu.hcmus.chat.admin.model.FriendCountRecord;
import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.admin.service.StatisticsService;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;

/**
 * Tab: every user with their number of direct friends, and the number when
 * friends of friends are counted too (admin requirement 7).
 * The "=, <, >" filter compares against the direct friend count; leave the
 * number empty to see everyone.
 *
 * Owner: Member A (admin).
 */
public class FriendCountPanel extends JPanel {

    private static final String[] COLUMNS = {
            "Tên đăng nhập", "Họ và tên", "Ngày tạo", "Bạn trực tiếp", "Tính cả bạn của bạn"
    };

    private final StatisticsService statisticsService;

    private DefaultTableModel friendTableModel;
    private JTextField searchField;
    private JComboBox<String> compareComboBox;
    private JTextField countField;
    private JComboBox<String> sortComboBox;
    private JLabel countLabel;

    public FriendCountPanel(StatisticsService statisticsService) {
        this.statisticsService = statisticsService;
        initUI();
        loadData();
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 12));
        setBackground(Theme.BG_SURFACE);
        setBorder(Theme.createCardBorder(12));

        searchField = AdminUi.createTextField("Họ tên hoặc tên đăng nhập", 14);
        compareComboBox = AdminUi.createCompareComboBox();
        countField = AdminUi.createTextField("Số", 4);
        sortComboBox = AdminUi.createComboBox("Họ tên (A-Z)", "Ngày tạo (mới nhất)");
        JButton filterButton = Theme.createPrimaryButton("Lọc");

        searchField.addActionListener(e -> loadData());
        countField.addActionListener(e -> loadData());
        sortComboBox.addActionListener(e -> loadData());
        filterButton.addActionListener(e -> loadData());

        JPanel filterBar = AdminUi.createFilterBar();
        filterBar.add(searchField);
        filterBar.add(AdminUi.createLabel("Số bạn trực tiếp"));
        filterBar.add(compareComboBox);
        filterBar.add(countField);
        filterBar.add(AdminUi.createLabel("Sắp xếp"));
        filterBar.add(sortComboBox);
        filterBar.add(filterButton);
        add(filterBar, BorderLayout.NORTH);

        friendTableModel = AdminUi.createReadOnlyModel(COLUMNS);
        JTable table = AdminUi.createTable(friendTableModel);
        AdminUi.setColumnWidths(table, 110, 150, 90, 100, 140);
        add(AdminUi.createTableScrollPane(table), BorderLayout.CENTER);

        countLabel = AdminUi.createCountLabel();
        add(countLabel, BorderLayout.SOUTH);
    }

    private void loadData() {
        // The picker lists "=", "<", ">" in the same order as CountComparison
        CountComparison comparison = CountComparison.values()[compareComboBox.getSelectedIndex()];
        UserSortOrder sortOrder = sortComboBox.getSelectedIndex() == 1
                ? UserSortOrder.CREATED_NEWEST
                : UserSortOrder.FULL_NAME;

        List<FriendCountRecord> rows;
        try {
            rows = statisticsService.getFriendCounts(searchField.getText(), comparison, countField.getText(),
                    sortOrder);
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
            return;
        }

        friendTableModel.setRowCount(0);
        for (FriendCountRecord row : rows) {
            friendTableModel.addRow(new Object[]{
                    row.username(),
                    row.fullName(),
                    AdminFormat.date(row.createdAt()),
                    row.directFriends(),
                    row.friendsWithFriendsOfFriends()
            });
        }
        countLabel.setText(rows.size() + " người dùng");
    }
}
