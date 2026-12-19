package edu.hcmus.chat.admin.service;

import edu.hcmus.chat.admin.dao.LoginHistoryDao;
import edu.hcmus.chat.admin.model.LoginRecord;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Admin requirement 2: the list of logins in time order.
 */
public class LoginHistoryService {

    private final LoginHistoryDao loginHistoryDao;

    public LoginHistoryService() {
        this(new LoginHistoryDao());
    }

    public LoginHistoryService(LoginHistoryDao loginHistoryDao) {
        this.loginHistoryDao = loginHistoryDao;
    }

    /**
     * Dates are typed as dd/MM/yyyy and may be left empty.
     * "To" is a whole day: logins on that day are included.
     */
    public List<LoginRecord> getLogins(String fromText, String toText, String keyword) throws ServiceException {
        LocalDate from = AdminInput.parseDate(fromText, "Từ ngày");
        LocalDate to = AdminInput.parseDate(toText, "Đến ngày");
        AdminInput.checkRange(from, to);

        LocalDateTime fromTime = from == null ? null : from.atStartOfDay();
        LocalDateTime beforeTime = to == null ? null : to.plusDays(1).atStartOfDay();
        try {
            return loginHistoryDao.findLogins(fromTime, beforeTime, keyword);
        } catch (SQLException e) {
            throw ServiceException.databaseError(e);
        }
    }
}
