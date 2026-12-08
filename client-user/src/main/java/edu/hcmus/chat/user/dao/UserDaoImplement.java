package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.*;

import java.sql.*;

public class UserDaoImplement implements UserDao {
    @Override
    public User findByUsername(String username) {
        String sql = "SELECT * FROM users WHERE username = ? AND deleted_at IS NULL";

        try (Connection connection = DatabaseConnection.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, username);

                try (ResultSet rs = statement.executeQuery()) {
                    if (rs.next()) {
                        return new User(
                            rs.getInt("user_id"),
                            rs.getString("username"),
                            rs.getString("password_hash"),
                            rs.getBoolean("must_change_password"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getString("address"),
                            rs.getDate("date_of_birth") != null ? rs.getDate("date_of_birth").toLocalDate() : null,
                            rs.getString("gender") != null ? GenderType.valueOf(rs.getString("gender")) : null,
                            AccountStatus.valueOf(rs.getString("account_status")),
                            UserRole.valueOf(rs.getString("role")),
                            rs.getString("public_key"),
                            rs.getString("encrypted_private_key"),
                            rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toLocalDateTime() : null,
                            rs.getTimestamp("updated_at") != null ? rs.getTimestamp("updated_at").toLocalDateTime() : null,
                            rs.getTimestamp("deleted_at") != null ? rs.getTimestamp("deleted_at").toLocalDateTime() : null
                        );
                    }
                }
        } catch (SQLException e) {
            System.err.println("Lỗi truy vấn findByUsername: " + e.getMessage());
            e.printStackTrace();
        }
        return null;
    }
        @Override 
        public boolean insertUser(User user, String passwordHash) {
            String sql = "INSERT INTO users (username, password_hash, full_name, email, address, date_of_birth, gender, account_status, role) " + "VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 'USER')";

            try (Connection conn = DatabaseConnection.getConnection();
            PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, user.username());
            stmt.setString(2, passwordHash);
            stmt.setString(3, user.fullName());
            stmt.setString(4, user.email());
            stmt.setString(5, user.address());
            stmt.setDate(6, user.dateOfBirth() != null ? Date.valueOf(user.dateOfBirth()) : null);
            stmt.setString(7, user.gender() != null ? user.gender().name() : "OTHER");

            int rowsAffected = stmt.executeUpdate();
            return rowsAffected > 0;
        }
        catch (SQLException e) {
            System.err.println("Lỗi thêm tài khoản mới vào CSDL: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean updatePasswordByEmail(String email, String newPasswordHash) {
        String sql = "UPDATE users SET password_hash = ?, must_change_password = TRUE WHERE email = ? AND deleted_at IS NULL";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, newPasswordHash);
            stmt.setString(2, email);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean updatePasswordByUsername(String username, String newPasswordHash) {
        String sql = "UPDATE users SET password_hash = ?, must_change_password = FALSE WHERE username = ? AND deleted_at IS NULL";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, newPasswordHash);
            stmt.setString(2, username);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }
}