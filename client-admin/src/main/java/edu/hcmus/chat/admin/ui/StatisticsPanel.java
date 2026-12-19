package edu.hcmus.chat.admin.ui;

import edu.hcmus.chat.admin.service.ServiceException;
import edu.hcmus.chat.admin.service.StatisticsService;
import edu.hcmus.chat.common.ui.Theme;

import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.util.List;

/**
 * Screen: statistics and reports (admin requirements 5 to 9).
 * Each report is its own panel; this screen only puts them in tabs
 * and hands every tab the same StatisticsService.
 *
 * Owner: Member A (admin).
 */
public class StatisticsPanel extends JPanel {

    private final StatisticsService statisticsService;

    public StatisticsPanel() {
        this(new StatisticsService());
    }

    public StatisticsPanel(StatisticsService statisticsService) {
        this.statisticsService = statisticsService;
        initUI();
    }

    private void initUI() {
        setLayout(new BorderLayout(0, 15));
        setBackground(Theme.BG_MAIN);
        setBorder(Theme.createPadding(20, 20, 20, 20));

        add(AdminUi.createPageHeader("THỐNG KÊ & BÁO CÁO",
                "Người dùng mới, bạn bè, mức độ hoạt động và biểu đồ theo năm"), BorderLayout.NORTH);

        List<Integer> chartYears = loadChartYears();

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(Theme.FONT_BOLD);
        tabs.addTab("Người dùng mới", new NewUsersPanel(statisticsService));
        tabs.addTab("Biểu đồ đăng ký", new YearlyChartPanel(
                "Số người đăng ký mới theo tháng", statisticsService::getMonthlyRegistrations, chartYears, true));
        tabs.addTab("Bạn bè", new FriendCountPanel(statisticsService));
        tabs.addTab("Người dùng hoạt động", new ActiveUsersPanel(statisticsService));
        tabs.addTab("Biểu đồ hoạt động", new YearlyChartPanel(
                "Số người dùng có mở ứng dụng theo tháng", statisticsService::getMonthlyActiveUsers, chartYears, false));
        add(tabs, BorderLayout.CENTER);
    }

    /**
     * If the database can't be reached, the charts still open with this year only.
     */
    private List<Integer> loadChartYears() {
        try {
            return statisticsService.getChartYears();
        } catch (ServiceException e) {
            AdminUi.showError(this, e);
            return List.of(LocalDate.now().getYear());
        }
    }
}
