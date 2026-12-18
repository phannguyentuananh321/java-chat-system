package edu.hcmus.chat.admin.dao;

import edu.hcmus.chat.common.model.UserRole;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;

/**
 * Counting queries for the statistics screen (admin requirements 6 to 9).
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
