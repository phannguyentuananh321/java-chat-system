package edu.hcmus.chat.admin.service;

import edu.hcmus.chat.admin.dao.SpamReportDao;
import edu.hcmus.chat.admin.dao.SpamReportSortOrder;
import edu.hcmus.chat.admin.dao.UserDao;
import edu.hcmus.chat.admin.model.SpamReportRecord;
import edu.hcmus.chat.common.model.ReportStatus;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Admin requirement 4: read spam reports, lock the reported account, or dismiss a report.
 */
public class SpamReportService {

    private final SpamReportDao spamReportDao;
    private final UserDao userDao;

    public SpamReportService() {
        this(new SpamReportDao(), new UserDao());
    }

    public SpamReportService(SpamReportDao spamReportDao, UserDao userDao) {
        this.spamReportDao = spamReportDao;
        this.userDao = userDao;
    }

    /**
     * Dates are typed as dd/MM/yyyy and may be left empty; "to" includes that whole day.
     */
    public List<SpamReportRecord> getReports(String fromText, String toText, String username,
                                             SpamReportSortOrder sortOrder) throws ServiceException {
        LocalDate from = AdminInput.parseDate(fromText, "Từ ngày");
        LocalDate to = AdminInput.parseDate(toText, "Đến ngày");
        AdminInput.checkRange(from, to);

        LocalDateTime fromTime = from == null ? null : from.atStartOfDay();
        LocalDateTime beforeTime = to == null ? null : to.plusDays(1).atStartOfDay();
        try {
            return spamReportDao.findReports(fromTime, beforeTime, username, sortOrder);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * Locks the user the report is about (requirement 4d). Every open report
     * about that user is marked as handled too, since the lock answers all of them.
     */
    public void lockReportedUser(int reportId) throws ServiceException {
        SpamReportRecord report = getExistingReport(reportId);
        try {
            User reportedUser = userDao.findById(report.reportedUserId());
            if (reportedUser == null) {
                throw new ServiceException("Người dùng không tồn tại hoặc đã bị xóa.");
            }
            if (reportedUser.role() == UserRole.ADMIN) {
                throw new ServiceException("Không thể khóa tài khoản quản trị viên.");
            }
            spamReportDao.lockReportedUser(report.reportedUserId());
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    /**
     * The admin decides the report is not spam. Only an open report can be dismissed.
     */
    public void dismissReport(int reportId) throws ServiceException {
        SpamReportRecord report = getExistingReport(reportId);
        if (report.status() != ReportStatus.OPEN) {
            throw new ServiceException("Báo cáo này đã được xử lý.");
        }
        try {
            if (!spamReportDao.dismiss(reportId)) {
                // Someone else handled it between the check and the update
                throw new ServiceException("Báo cáo này đã được xử lý.");
            }
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }

    private SpamReportRecord getExistingReport(int reportId) throws ServiceException {
        try {
            SpamReportRecord report = spamReportDao.findById(reportId);
            if (report == null) {
                throw new ServiceException("Báo cáo không tồn tại.");
            }
            return report;
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }
}
