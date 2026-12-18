package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.dao.SpamReportSortOrder;
import edu.hcmus.chat.admin.model.SpamReportRecord;
import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.admin.service.SpamReportService;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Screen: spam reports sent by users (admin requirement 4).
 * The admin reads a report, then either locks the reported account or dismisses it.
 *
 * Owner: Member A (admin).
 */
public class SpamReportPanel extends JPanel {

    private static final String[] COLUMNS = {
            "Mã", "Thời gian", "Người báo cáo", "Người bị báo cáo", "Lý do", "Trạng thái"
    };

    private final SpamReportService spamReportService;

    private DefaultTableModel reportTableModel;
    private JTable reportTable;
    private JTextField fromField;
    private JTextField toField;
    private JTextField usernameField;
    private JComboBox<String> sortComboBox;
    private JLabel countLabel;

    // Rows currently in the table, same order, so a selected row maps to a report
    private List<SpamReportRecord> shownReports = new ArrayList<>();

    public SpamReportPanel() {
        this(new SpamReportService());
    }

    public SpamReportPanel(SpamReportService spamReportService) {
        this.spamReportService = spamReportService;
        initUI();
        loadData();
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 15));
        setBackground(Theme.BG_MAIN);
        setBorder(Theme.createPadding(20, 20, 20, 20));

        add(AdminUi.createPageHeader("BÁO CÁO SPAM",
                "Xem các báo cáo spam từ người dùng và khóa tài khoản vi phạm"), BorderLayout.NORTH);

        JPanel card = AdminUi.createCard();
        card.add(createFilterBar(), BorderLayout.NORTH);

        reportTableModel = AdminUi.createReadOnlyModel(COLUMNS);
        reportTable = AdminUi.createTable(reportTableModel);
        AdminUi.setColumnWidths(reportTable, 40, 115, 105, 115, 230, 90);
        card.add(AdminUi.createTableScrollPane(reportTable), BorderLayout.CENTER);

        countLabel = AdminUi.createCountLabel();
        card.add(countLabel, BorderLayout.SOUTH);
        add(card, BorderLayout.CENTER);

        add(createActionBar(), BorderLayout.SOUTH);
    }

    /**
     * Labels are short ("Từ", "Đến") so the row fits in one line.
     * The username box matches both the reporter and the reported user.
     */
    private JPanel createFilterBar() {
        JPanel bar = AdminUi.createFilterBar();
        fromField = AdminUi.createDateField();
        toField = AdminUi.createDateField();
        usernameField = AdminUi.createTextField("Tên đăng nhập", 12);
        sortComboBox = AdminUi.createComboBox("Thời gian (mới nhất)", "Tên đăng nhập (A-Z)");
        JButton filterButton = Theme.createPrimaryButton("Lọc");

        fromField.addActionListener(e -> loadData());
        toField.addActionListener(e -> loadData());
        usernameField.addActionListener(e -> loadData());
        sortComboBox.addActionListener(e -> loadData());
        filterButton.addActionListener(e -> loadData());

        bar.add(AdminUi.createLabel("Từ"));
        bar.add(fromField);
        bar.add(AdminUi.createLabel("Đến"));
        bar.add(toField);
        bar.add(usernameField);
        bar.add(AdminUi.createLabel("Sắp xếp"));
        bar.add(sortComboBox);
        bar.add(filterButton);
        return bar;
    }

    private JPanel createActionBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        bar.setOpaque(false);

        JButton dismissButton = Theme.createSecondaryButton("Bỏ qua báo cáo");
        JButton lockButton = AdminUi.createDangerButton("Khóa tài khoản bị báo cáo");
        dismissButton.addActionListener(e -> dismissSelectedReport());
        lockButton.addActionListener(e -> lockReportedUser());

        bar.add(dismissButton);
        bar.add(lockButton);
        return bar;
    }

    private void loadData() {
        SpamReportSortOrder sortOrder = sortComboBox.getSelectedIndex() == 1
                ? SpamReportSortOrder.REPORTED_USERNAME
                : SpamReportSortOrder.NEWEST;
        try {
            shownReports = spamReportService.getReports(fromField.getText(), toField.getText(),
                    usernameField.getText(), sortOrder);
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
            return;
        }

        reportTableModel.setRowCount(0);
        for (SpamReportRecord report : shownReports) {
            reportTableModel.addRow(new Object[]{
                    report.reportId(),
                    AdminFormat.dateTime(report.createdAt()),
                    report.reporterUsername(),
                    report.reportedUsername(),
                    report.reason() == null ? "—" : report.reason(),
                    AdminFormat.reportStatus(report.status())
            });
        }
        countLabel.setText(shownReports.size() + " báo cáo");
    }

    /**
     * Shows a warning and returns null when nothing is selected.
     */
    private SpamReportRecord getSelectedReport() {
        int row = reportTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "Vui lòng chọn một báo cáo trong bảng.",
                    "Thông báo", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return shownReports.get(row);
    }

    private void lockReportedUser() {
        SpamReportRecord report = getSelectedReport();
        if (report == null) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                "Khóa tài khoản \"" + report.reportedUsername() + "\"? Người dùng sẽ bị đăng xuất và không thể "
                        + "đăng nhập.\nCác báo cáo chưa xử lý về người này sẽ được đánh dấu là đã xử lý.",
                "Xác nhận khóa", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            spamReportService.lockReportedUser(report.reportId());
            loadData();
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
        }
    }

    private void dismissSelectedReport() {
        SpamReportRecord report = getSelectedReport();
        if (report == null) {
            return;
        }
        try {
            spamReportService.dismissReport(report.reportId());
            loadData();
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
        }
    }
}
