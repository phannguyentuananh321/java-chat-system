package edu.hcmus.chat.admin.service;

import edu.hcmus.chat.admin.dao.CountComparison;
import edu.hcmus.chat.admin.dao.StatisticsDao;
import edu.hcmus.chat.admin.dao.UserDao;
import edu.hcmus.chat.admin.dao.UserSortOrder;
import edu.hcmus.chat.admin.model.FriendCountRecord;
import edu.hcmus.chat.admin.model.UserActivityRecord;
import edu.hcmus.chat.common.model.User;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Admin requirements 5 to 9: the reports on the statistics screen.
 */
public class StatisticsService {

    private final StatisticsDao statisticsDao;
    private final UserDao userDao;

    public StatisticsService() {
        this(new StatisticsDao(), new UserDao());
    }

    public StatisticsService(StatisticsDao statisticsDao, UserDao userDao) {
        this.statisticsDao = statisticsDao;
        this.userDao = userDao;
    }

    /**
     * Users who registered between two dates, both days included (requirement 5).
     * Both dates are required, the requirement is "pick a time range".
     */
    public List<User> getNewUsers(String fromText, String toText, String keyword, UserSortOrder sortOrder)
            throws ServiceException {
        LocalDate from = AdminInput.parseRequiredDate(fromText, "Từ ngày");
        LocalDate to = AdminInput.parseRequiredDate(toText, "Đến ngày");
        AdminInput.checkRange(from, to);
        try {
            return userDao.findNewUsers(from.atStartOfDay(), to.plusDays(1).atStartOfDay(), keyword, sortOrder);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Users with their direct friend count and the count including friends of
     * friends (requirement 7). countText may be empty: then there is no count filter.
     */
    public List<FriendCountRecord> getFriendCounts(String keyword, CountComparison comparison, String countText,
                                                   UserSortOrder sortOrder) throws ServiceException {
        Integer count = AdminInput.parseCount(countText);
        try {
            return statisticsDao.findFriendCounts(keyword, comparison, count, sortOrder);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Users active between two dates, both days included, with their app opens,
     * people chatted with and groups chatted in (requirement 8).
     * The "=, <, >" filter compares the app open count; countText may be empty.
     */
    public List<UserActivityRecord> getUserActivity(String fromText, String toText, String keyword,
                                                    CountComparison comparison, String countText,
                                                    UserSortOrder sortOrder) throws ServiceException {
        LocalDate from = AdminInput.parseRequiredDate(fromText, "Từ ngày");
        LocalDate to = AdminInput.parseRequiredDate(toText, "Đến ngày");
        AdminInput.checkRange(from, to);
        Integer count = AdminInput.parseCount(countText);
        try {
            return statisticsDao.findUserActivity(from.atStartOfDay(), to.plusDays(1).atStartOfDay(), keyword,
                    comparison, count, sortOrder);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Users who opened the app, per month, 12 numbers, January first (requirement 9).
     */
    public int[] getMonthlyActiveUsers(int year) throws ServiceException {
        try {
            return statisticsDao.countActiveUsersByMonth(year);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Years the charts can show, newest first: from this year back to the year
     * of the oldest account.
     */
    public List<Integer> getChartYears() throws ServiceException {
        int thisYear = LocalDate.now().getYear();
        int firstYear;
        try {
            firstYear = statisticsDao.findFirstYear();
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
        if (firstYear == 0 || firstYear > thisYear) {
            firstYear = thisYear;
        }

        List<Integer> years = new ArrayList<>();
        for (int year = thisYear; year >= firstYear; year--) {
            years.add(year);
        }
        return years;
    }

    /**
     * New registrations per month, 12 numbers, January first (requirement 6).
     */
    public int[] getMonthlyRegistrations(int year) throws ServiceException {
        try {
            return statisticsDao.countRegistrationsByMonth(year);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }
}
