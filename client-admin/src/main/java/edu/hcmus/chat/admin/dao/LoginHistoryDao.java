package edu.hcmus.chat.admin.dao;

import edu.hcmus.chat.admin.model.LoginRecord;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Logins of every user (admin requirement 2). One login = one row of user_sessions.
 */
public class LoginHistoryDao {

    /**
     * Logins newest first. Every filter is optional (null or blank = no filter).
     *
     * Deleted users are kept on purpose: their logins still happened.
     *
     * @param from    earliest login time, included
     * @param before  logins strictly before this time
     * @param keyword part of the username or full name
     */
    public List<LoginRecord> findLogins(LocalDateTime from, LocalDateTime before, String keyword) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT s.session_id, s.login_at, u.user_id, u.username, u.full_name "
                        + "FROM user_sessions s JOIN users u ON u.user_id = s.user_id WHERE 1 = 1");
        List<Object> parameters = new ArrayList<>();

        if (from != null) {
            sql.append(" AND s.login_at >= ?");
            parameters.add(from);
        }
        if (before != null) {
            sql.append(" AND s.login_at < ?");
            parameters.add(before);
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (u.username LIKE ? OR u.full_name LIKE ?)");
            String pattern = Database.containsPattern(keyword);
            parameters.add(pattern);
            parameters.add(pattern);
        }
        sql.append(" ORDER BY s.login_at DESC, s.session_id DESC");

        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            Database.setParameters(statement, parameters);
            List<LoginRecord> logins = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    logins.add(new LoginRecord(
                            resultSet.getLong("session_id"),
                            resultSet.getInt("user_id"),
                            resultSet.getString("username"),
                            resultSet.getString("full_name"),
                            resultSet.getObject("login_at", LocalDateTime.class)));
                }
            }
            return logins;
        }
    }
}
