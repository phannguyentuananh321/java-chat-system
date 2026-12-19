package edu.hcmus.chat.admin.dao;

import edu.hcmus.chat.admin.model.FriendCountRecord;
import edu.hcmus.chat.admin.model.UserActivityRecord;
import edu.hcmus.chat.common.model.UserRole;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Counting queries for the statistics screen (admin requirements 6 to 9).
 * MySQL 8 is required for the WITH ... AS steps.
 *
 * Only normal users are counted, admin accounts are left out.
 * The yearly charts are history, so deleted users still count in the months
 * they registered or were active.
 */
public class StatisticsDao {

    /**
     * Year of the oldest account, or 0 when there are no users.
     */
    public int findFirstYear() throws SQLException {
        String sql = "SELECT MIN(YEAR(created_at)) FROM users";
        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            resultSet.next();
            return resultSet.getInt(1); // getInt gives 0 for NULL
        }
    }

    /**
     * New registrations per month of one year (requirement 6).
     * Returns 12 numbers, index 0 = January.
     */
    public int[] countRegistrationsByMonth(int year) throws SQLException {
        String sql = "SELECT MONTH(created_at) AS month, COUNT(*) AS total FROM users "
                + "WHERE role = ? AND created_at >= ? AND created_at < ? "
                + "GROUP BY MONTH(created_at)";
        return countByMonth(sql, year);
    }

    /**
     * Every normal user with two friend counts (requirement 7).
     *
     * The query is built in two named steps (WITH ... AS):
     * - live_edges: friendships in both directions (the friend_edges view),
     *   leaving out deleted users so they are not counted as friends.
     * - reach: for each user, every person one or two steps away. UNION (not
     *   UNION ALL) removes repeats, so a person reachable twice counts once.
     *   "f.friend_id <> d.user_id" keeps a user out of their own count.
     *
     * @param keyword        part of the username or full name; null or blank = no filter
     * @param comparison     how to compare the direct friend count; ignored when count is null
     * @param count          the number to compare with; null = no count filter
     */
    public List<FriendCountRecord> findFriendCounts(String keyword, CountComparison comparison, Integer count,
                                                    UserSortOrder sortOrder) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "WITH live_edges AS ("
                        + " SELECT e.user_id, e.friend_id FROM friend_edges e"
                        + " JOIN users a ON a.user_id = e.user_id AND a.deleted_at IS NULL"
                        + " JOIN users b ON b.user_id = e.friend_id AND b.deleted_at IS NULL"
                        + "), reach AS ("
                        + " SELECT user_id, friend_id AS person_id FROM live_edges"
                        + " UNION"
                        + " SELECT d.user_id, f.friend_id FROM live_edges d"
                        + " JOIN live_edges f ON f.user_id = d.friend_id"
                        + " WHERE f.friend_id <> d.user_id"
                        + ") "
                        + "SELECT u.user_id, u.username, u.full_name, u.created_at,"
                        + " COALESCE(direct.total, 0) AS direct_friends,"
                        + " COALESCE(network.total, 0) AS network_friends "
                        + "FROM users u "
                        + "LEFT JOIN (SELECT user_id, COUNT(*) AS total FROM live_edges GROUP BY user_id) direct"
                        + " ON direct.user_id = u.user_id "
                        + "LEFT JOIN (SELECT user_id, COUNT(*) AS total FROM reach GROUP BY user_id) network"
                        + " ON network.user_id = u.user_id "
                        + "WHERE u.deleted_at IS NULL AND u.role = ?");
        List<Object> parameters = new ArrayList<>();
        parameters.add(UserRole.USER.name());

        appendNameFilter(sql, parameters, keyword);
        if (count != null) {
            sql.append(" AND COALESCE(direct.total, 0) ").append(comparison.sqlOperator()).append(" ?");
            parameters.add(count);
        }
        appendUserOrder(sql, sortOrder);

        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            Database.setParameters(statement, parameters);
            List<FriendCountRecord> rows = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    rows.add(new FriendCountRecord(
                            resultSet.getInt("user_id"),
                            resultSet.getString("username"),
                            resultSet.getString("full_name"),
                            resultSet.getObject("created_at", LocalDateTime.class),
                            resultSet.getInt("direct_friends"),
                            resultSet.getInt("network_friends")));
                }
            }
            return rows;
        }
    }

    /**
     * Users who did something inside a time range, with three numbers each (requirement 8).
     * A user is listed when at least one of the three numbers is above 0.
     *
     * Three named steps, one per number, each grouped by user:
     * - opens: logins started in the range
     * - direct_chats: different chat partners in 1-1 chats where the user sent a message;
     *   the partner is whichever side of the (low id, high id) pair is not the sender
     * - group_chats: different groups where the user sent a message
     *
     * @param from       start of the range, included
     * @param before     end of the range, not included
     * @param comparison how to compare the app open count; ignored when count is null
     * @param count      the number to compare with; null = no count filter
     */
    public List<UserActivityRecord> findUserActivity(LocalDateTime from, LocalDateTime before, String keyword,
                                                     CountComparison comparison, Integer count,
                                                     UserSortOrder sortOrder) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "WITH opens AS ("
                        + " SELECT user_id, COUNT(*) AS total FROM user_sessions"
                        + " WHERE login_at >= ? AND login_at < ?"
                        + " GROUP BY user_id"
                        + "), direct_chats AS ("
                        + " SELECT m.sender_id AS user_id,"
                        + " COUNT(DISTINCT IF(c.direct_user_low_id = m.sender_id,"
                        + " c.direct_user_high_id, c.direct_user_low_id)) AS total"
                        + " FROM messages m JOIN conversations c ON c.conversation_id = m.conversation_id"
                        + " WHERE c.conversation_type = 'DIRECT' AND m.sent_at >= ? AND m.sent_at < ?"
                        + " GROUP BY m.sender_id"
                        + "), group_chats AS ("
                        + " SELECT m.sender_id AS user_id, COUNT(DISTINCT m.conversation_id) AS total"
                        + " FROM messages m JOIN conversations c ON c.conversation_id = m.conversation_id"
                        + " WHERE c.conversation_type = 'GROUP' AND m.sent_at >= ? AND m.sent_at < ?"
                        + " GROUP BY m.sender_id"
                        + ") "
                        + "SELECT u.user_id, u.username, u.full_name, u.created_at,"
                        + " COALESCE(o.total, 0) AS app_opens,"
                        + " COALESCE(d.total, 0) AS chatted_with,"
                        + " COALESCE(g.total, 0) AS chatted_groups "
                        + "FROM users u "
                        + "LEFT JOIN opens o ON o.user_id = u.user_id "
                        + "LEFT JOIN direct_chats d ON d.user_id = u.user_id "
                        + "LEFT JOIN group_chats g ON g.user_id = u.user_id "
                        + "WHERE u.deleted_at IS NULL AND u.role = ?"
                        + " AND (o.total IS NOT NULL OR d.total IS NOT NULL OR g.total IS NOT NULL)");
        List<Object> parameters = new ArrayList<>();
        // the same range for each of the three steps
        for (int i = 0; i < 3; i++) {
            parameters.add(from);
            parameters.add(before);
        }
        parameters.add(UserRole.USER.name());

        appendNameFilter(sql, parameters, keyword);
        if (count != null) {
            sql.append(" AND COALESCE(o.total, 0) ").append(comparison.sqlOperator()).append(" ?");
            parameters.add(count);
        }
        appendUserOrder(sql, sortOrder);

        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            Database.setParameters(statement, parameters);
            List<UserActivityRecord> rows = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    rows.add(new UserActivityRecord(
                            resultSet.getInt("user_id"),
                            resultSet.getString("username"),
                            resultSet.getString("full_name"),
                            resultSet.getObject("created_at", LocalDateTime.class),
                            resultSet.getInt("app_opens"),
                            resultSet.getInt("chatted_with"),
                            resultSet.getInt("chatted_groups")));
                }
            }
            return rows;
        }
    }

    /**
     * Users who opened the app at least once, per month of one year (requirement 9).
     * A user active in March and April counts once in each month.
     */
    public int[] countActiveUsersByMonth(int year) throws SQLException {
        String sql = "SELECT MONTH(s.login_at) AS month, COUNT(DISTINCT s.user_id) AS total "
                + "FROM user_sessions s JOIN users u ON u.user_id = s.user_id "
                + "WHERE u.role = ? AND s.login_at >= ? AND s.login_at < ? "
                + "GROUP BY MONTH(s.login_at)";
        return countByMonth(sql, year);
    }

    /**
     * "AND (username LIKE ? OR full_name LIKE ?)" on the users table aliased as u.
     */
    private static void appendNameFilter(StringBuilder sql, List<Object> parameters, String keyword) {
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (u.username LIKE ? OR u.full_name LIKE ?)");
            String pattern = Database.containsPattern(keyword);
            parameters.add(pattern);
            parameters.add(pattern);
        }
    }

    private static void appendUserOrder(StringBuilder sql, UserSortOrder sortOrder) {
        if (sortOrder == UserSortOrder.CREATED_NEWEST) {
            sql.append(" ORDER BY u.created_at DESC, u.user_id DESC");
        } else {
            sql.append(" ORDER BY u.full_name ASC, u.username ASC");
        }
    }

    /**
     * Runs a "month, total" query whose parameters are: role, start of year, start of next year.
     * Months without rows stay 0.
     */
    private int[] countByMonth(String sql, int year) throws SQLException {
        int[] totals = new int[12];
        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, UserRole.USER.name());
            statement.setObject(2, LocalDateTime.of(year, 1, 1, 0, 0));
            statement.setObject(3, LocalDateTime.of(year + 1, 1, 1, 0, 0));
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    totals[resultSet.getInt("month") - 1] = resultSet.getInt("total");
                }
            }
        }
        return totals;
    }
}
