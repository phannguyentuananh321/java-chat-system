package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.GenderType;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.common.model.UserRole;
import edu.hcmus.chat.user.model.UserProfile;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.Optional;

public class UserDaoImplement implements UserDao {

    private static final String USER_COLUMNS =
            "user_id, username, password_hash, must_change_password, full_name, email, address, "
                    + "date_of_birth, gender, account_status, role, public_key, encrypted_private_key, "
                    + "created_at, updated_at, deleted_at";

    private static final String PROFILE_COLUMNS =
            "user_id, username, full_name, email, address, date_of_birth, gender, version";

    @Override
    public Optional<User> findByUsername(String username) {
        String sql = "SELECT " + USER_COLUMNS + " FROM users WHERE username = ? AND deleted_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            return readSingle(statement);
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi truy vấn người dùng theo username", e);
        }
    }

    @Override
    public Optional<User> findByEmail(String email) {
        String sql = "SELECT " + USER_COLUMNS + " FROM users WHERE email = ? AND deleted_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, email);
            return readSingle(statement);
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi truy vấn người dùng theo email", e);
        }
    }

    @Override
    public Optional<User> findByUsernameForUpdate(Connection connection, String username) {
        String sql = "SELECT " + USER_COLUMNS + " FROM users WHERE username = ? AND deleted_at IS NULL FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, username);
            return readSingle(statement);
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi khoá người dùng theo username", e);
        }
    }

    @Override
    public Optional<User> findByIdForUpdate(Connection connection, int userId) {
        String sql = "SELECT " + USER_COLUMNS + " FROM users WHERE user_id = ? AND deleted_at IS NULL FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            return readSingle(statement);
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi khoá người dùng theo id", e);
        }
    }

    @Override
    public Optional<UserProfile> findProfileById(int userId) {
        String sql = "SELECT " + PROFILE_COLUMNS + " FROM users WHERE user_id = ? AND deleted_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            return readSingleProfile(statement);
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi đọc hồ sơ người dùng", e);
        }
    }

    @Override
    public Optional<UserProfile> findProfileByIdForUpdate(Connection connection, int userId) {
        String sql = "SELECT " + PROFILE_COLUMNS + " FROM users WHERE user_id = ? AND deleted_at IS NULL FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, userId);
            return readSingleProfile(statement);
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi khoá hồ sơ người dùng", e);
        }
    }

    @Override
    public int updateProfile(Connection connection, int userId, String fullName, String email, String address,
                             LocalDate dateOfBirth, GenderType gender, int expectedVersion) {
        String sql = "UPDATE users SET full_name = ?, email = ?, address = ?, date_of_birth = ?, gender = ?, "
                + "version = version + 1 "
                + "WHERE user_id = ? AND version = ? AND deleted_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, fullName);
            statement.setString(2, email);
            statement.setString(3, address);
            setDate(statement, 4, dateOfBirth);
            if (gender == null) {
                statement.setNull(5, Types.VARCHAR);
            } else {
                statement.setString(5, gender.name());
            }
            statement.setInt(6, userId);
            statement.setInt(7, expectedVersion);
            return statement.executeUpdate();
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                throw new DuplicateKeyException("Email đã được sử dụng bởi tài khoản khác", e);
            }
            throw new DataAccessException("Lỗi cập nhật hồ sơ người dùng", e);
        }
    }

    @Override
    public void insertUser(User user, String passwordHash) {
        String sql = "INSERT INTO users (username, password_hash, full_name, email, address, date_of_birth, gender, account_status, role, public_key, encrypted_private_key) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, user.username());
            statement.setString(2, passwordHash);
            statement.setString(3, user.fullName());
            statement.setString(4, user.email());
            statement.setString(5, user.address());
            setDate(statement, 6, user.dateOfBirth());
            statement.setString(7, user.gender() == null ? GenderType.OTHER.name() : user.gender().name());
            statement.setString(8, AccountStatus.ACTIVE.name());
            statement.setString(9, UserRole.USER.name());
            statement.setString(10, user.publicKey());
            statement.setString(11, user.encryptedPrivateKey());
            int rows = statement.executeUpdate();
            if (rows == 0) {
                throw new DataAccessException("Không tạo được tài khoản");
            }
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                throw new DuplicateKeyException("Username hoặc email đã tồn tại", e);
            }
            throw new DataAccessException("Lỗi thêm tài khoản mới vào CSDL", e);
        }
    }

    @Override
    public int updatePasswordByUserId(Connection connection, int userId, String passwordHash, boolean mustChangePassword) {
        String sql = "UPDATE users SET password_hash = ?, must_change_password = ? "
                + "WHERE user_id = ? AND deleted_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, passwordHash);
            statement.setBoolean(2, mustChangePassword);
            statement.setInt(3, userId);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi cập nhật mật khẩu", e);
        }
    }

    @Override
    public int updatePasswordByUserId(int userId, String passwordHash, boolean mustChangePassword) {
        try (Connection connection = DatabaseConnection.getConnection()) {
            return updatePasswordByUserId(connection, userId, passwordHash, mustChangePassword);
        } catch (SQLException e) {
            throw new DataAccessException("Không mở được kết nối để cập nhật mật khẩu", e);
        }
    }

    @Override
    public int updateUserKeys(int userId, String publicKey, String encryptedPrivateKey) {
        String sql = "UPDATE users SET public_key = ?, encrypted_private_key = ? "
                + "WHERE user_id = ? AND deleted_at IS NULL";
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, publicKey);
            statement.setString(2, encryptedPrivateKey);
            statement.setInt(3, userId);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi cập nhật khoá mã hoá của người dùng", e);
        }
    }

    @Override
    public int updateEncryptedPrivateKey(Connection connection, int userId, String encryptedPrivateKey) {
        String sql = "UPDATE users SET encrypted_private_key = ? WHERE user_id = ? AND deleted_at IS NULL";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, encryptedPrivateKey);
            statement.setInt(2, userId);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Lỗi cập nhật khoá riêng đã mã hoá", e);
        }
    }

    private Optional<UserProfile> readSingleProfile(PreparedStatement statement) throws SQLException {
        try (ResultSet rs = statement.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(mapProfile(rs));
        }
    }

    private static UserProfile mapProfile(ResultSet rs) throws SQLException {
        String gender = rs.getString("gender");
        return new UserProfile(
                rs.getInt("user_id"),
                rs.getString("username"),
                rs.getString("full_name"),
                rs.getString("email"),
                rs.getString("address"),
                rs.getDate("date_of_birth") == null ? null : rs.getDate("date_of_birth").toLocalDate(),
                gender == null ? null : GenderType.valueOf(gender),
                rs.getInt("version")
        );
    }

    private Optional<User> readSingle(PreparedStatement statement) throws SQLException {
        try (ResultSet rs = statement.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(mapUser(rs));
        }
    }

    private static User mapUser(ResultSet rs) throws SQLException {
        String gender = rs.getString("gender");
        return new User(
                rs.getInt("user_id"),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getBoolean("must_change_password"),
                rs.getString("full_name"),
                rs.getString("email"),
                rs.getString("address"),
                rs.getDate("date_of_birth") == null ? null : rs.getDate("date_of_birth").toLocalDate(),
                gender == null ? null : GenderType.valueOf(gender),
                AccountStatus.valueOf(rs.getString("account_status")),
                UserRole.valueOf(rs.getString("role")),
                rs.getString("public_key"),
                rs.getString("encrypted_private_key"),
                rs.getTimestamp("created_at") == null ? null : rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toLocalDateTime(),
                rs.getTimestamp("deleted_at") == null ? null : rs.getTimestamp("deleted_at").toLocalDateTime()
        );
    }

    private static void setDate(PreparedStatement statement, int index, java.time.LocalDate date) throws SQLException {
        if (date == null) {
            statement.setNull(index, Types.DATE);
        } else {
            statement.setDate(index, Date.valueOf(date));
        }
    }

    private static boolean isUniqueViolation(SQLException e) {
        String sqlState = e.getSQLState();
        return (sqlState != null && sqlState.startsWith("23")) || e.getErrorCode() == 1062;
    }
}
