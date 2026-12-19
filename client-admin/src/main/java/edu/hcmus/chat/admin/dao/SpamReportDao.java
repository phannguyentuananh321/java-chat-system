package edu.hcmus.chat.admin.dao;

import edu.hcmus.chat.admin.model.SpamReportRecord;
import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.ReportStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Spam reports sent from the user app, and what the admin does with them
 * (admin requirement 4).
 */
public class SpamReportDao {

    private static final String REPORT_COLUMNS =
            "SELECT r.report_id, r.created_at, r.reason, r.status, r.reported_user_id, "
                    + "reporter.username AS reporter_username, reported.username AS reported_username "
                    + "FROM spam_reports r "
                    + "JOIN users reporter ON reporter.user_id = r.reporter_user_id "
                    + "JOIN users reported ON reported.user_id = r.reported_user_id";

    /**
     * Every filter is optional (null or blank = no filter).
     *
     * @param from     earliest report time, included
     * @param before   reports strictly before this time
     * @param username part of the reporter's or the reported user's username
     */
    public List<SpamReportRecord> findReports(LocalDateTime from, LocalDateTime before, String username,
                                              SpamReportSortOrder sortOrder) throws SQLException {
        StringBuilder sql = new StringBuilder(REPORT_COLUMNS + " WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();

        if (from != null) {
            sql.append(" AND r.created_at >= ?");
            parameters.add(from);
        }
        if (before != null) {
            sql.append(" AND r.created_at < ?");
            parameters.add(before);
        }
        if (username != null && !username.isBlank()) {
            sql.append(" AND (reporter.username LIKE ? OR reported.username LIKE ?)");
            String pattern = Database.containsPattern(username);
            parameters.add(pattern);
            parameters.add(pattern);
        }

        if (sortOrder == SpamReportSortOrder.REPORTED_USERNAME) {
            sql.append(" ORDER BY reported.username ASC, r.created_at DESC");
        } else {
            sql.append(" ORDER BY r.created_at DESC, r.report_id DESC");
        }

        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            Database.setParameters(statement, parameters);
            List<SpamReportRecord> reports = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    reports.add(readReport(resultSet));
                }
            }
            return reports;
        }
    }

    /**
     * Returns null when there is no such report.
     */
    public SpamReportRecord findById(int reportId) throws SQLException {
        String sql = REPORT_COLUMNS + " WHERE r.report_id = ?";
        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, reportId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readReport(resultSet) : null;
            }
        }
    }

    /**
     * Marks an open report as dismissed. Returns false when it was not open any more
     * (the WHERE checks the status, so two admins can't both handle it).
     */
    public boolean dismiss(int reportId) throws SQLException {
        String sql = "UPDATE spam_reports SET status = ?, handled_at = CURRENT_TIMESTAMP "
                + "WHERE report_id = ? AND status = ?";
        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, ReportStatus.DISMISSED.name());
            statement.setInt(2, reportId);
            statement.setString(3, ReportStatus.OPEN.name());
            return statement.executeUpdate() > 0;
        }
    }

    /**
     * Locks the reported account, ends its open sessions, and marks every open
     * report about that user as reviewed. One transaction: all of it or nothing.
     */
    public void lockReportedUser(int reportedUserId) throws SQLException {
        String lockUser = "UPDATE users SET account_status = ? WHERE user_id = ? AND deleted_at IS NULL";
        String closeReports = "UPDATE spam_reports SET status = ?, handled_at = CURRENT_TIMESTAMP "
                + "WHERE reported_user_id = ? AND status = ?";

        try (Connection connection = Database.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement lockStatement = connection.prepareStatement(lockUser);
                 PreparedStatement reportStatement = connection.prepareStatement(closeReports)) {
                lockStatement.setString(1, AccountStatus.LOCKED.name());
                lockStatement.setInt(2, reportedUserId);
                lockStatement.executeUpdate();

                UserDao.closeOpenSessions(connection, reportedUserId);

                reportStatement.setString(1, ReportStatus.REVIEWED.name());
                reportStatement.setInt(2, reportedUserId);
                reportStatement.setString(3, ReportStatus.OPEN.name());
                reportStatement.executeUpdate();

                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private SpamReportRecord readReport(ResultSet resultSet) throws SQLException {
        return new SpamReportRecord(
                resultSet.getInt("report_id"),
                resultSet.getObject("created_at", LocalDateTime.class),
                resultSet.getString("reporter_username"),
                resultSet.getInt("reported_user_id"),
                resultSet.getString("reported_username"),
                resultSet.getString("reason"),
                ReportStatus.valueOf(resultSet.getString("status")));
    }
}
