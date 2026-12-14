package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.ui.DummyUserData.DummyFriend;
import edu.hcmus.chat.user.ui.DummyUserData.DummyFriendRequest;
import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class FriendDaoImplement implements FriendDao {

    private static String likePattern(String raw) {
        if (raw == null) {
            return "%";
        }
        String escaped = raw.trim()
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return escaped.isEmpty() ? "%" : "%" + escaped + "%";
    }

    @Override
    public List<DummyFriend> findFriendsByUserId(int currentUserId, Instant onlineSince, String nameFilter) {
        List<DummyFriend> friends = new ArrayList<>();
        String sql = """
        SELECT u.user_id, u.username, u.full_name, u.email,
               EXISTS (
                SELECT 1 FROM user_sessions s
                WHERE s.user_id = u.user_id AND s.logout_at IS NULL AND s.last_seen_at >= ?
               ) AS is_online
            FROM friendships f
            JOIN users u ON u.user_id = CASE WHEN f.user_low_id = ? THEN f.user_high_id ELSE f.user_low_id END
            WHERE (f.user_low_id = ? OR f.user_high_id = ?) AND u.deleted_at IS NULL
              AND (u.username LIKE ? OR u.full_name LIKE ?)
            ORDER BY u.full_name
        """;

        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            String pattern = likePattern(nameFilter);
            stmt.setTimestamp(1, Timestamp.from(onlineSince));
            stmt.setInt(2, currentUserId);
            stmt.setInt(3, currentUserId);
            stmt.setInt(4, currentUserId);
            stmt.setString(5, pattern);
            stmt.setString(6, pattern);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    friends.add(new DummyFriend(
                            rs.getInt("user_id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getBoolean("is_online")
                    ));
                }
            }
        }
        catch (SQLException e) {
            e.printStackTrace();
        }
        return friends;
    }

    @Override
    public List<DummyFriendRequest> findPendingRequestsByReceiverId(int currentUserId, String nameFilter) {
        List<DummyFriendRequest> requests = new ArrayList<>();
        String sql = """
        SELECT fr.request_id, u.user_id AS sender_id, u.full_name, u.email, DATE_FORMAT(fr.created_at, '%d/%m/%Y %H:%i') AS request_time
        FROM friend_requests fr
        JOIN users u ON u.user_id = fr.sender_id
        WHERE fr.receiver_id = ? AND fr.status = 'PENDING' AND u.deleted_at IS NULL
          AND NOT EXISTS (
            SELECT 1 FROM user_blocks b
            WHERE b.blocker_user_id = fr.receiver_id AND b.blocked_user_id = fr.sender_id
          )
          AND (u.username LIKE ? OR u.full_name LIKE ?)
        ORDER BY fr.created_at DESC
        """;

        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            String pattern = likePattern(nameFilter);
            stmt.setInt(1, currentUserId);
            stmt.setString(2, pattern);
            stmt.setString(3, pattern);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    requests.add(new DummyFriendRequest(
                            rs.getInt("request_id"),
                            rs.getInt("sender_id"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getString("request_time")
                    ));
                }
            }
        }
        catch (SQLException e) {
            e.printStackTrace();
        }
        return requests;
    }

    @Override
    public List<DummyFriend> searchUsers(String query, int currentUserId, Instant onlineSince) {
        List<DummyFriend> results = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return results;
        }
        String sql = """
        SELECT u.user_id, u.username, u.full_name, u.email,
               EXISTS (
                SELECT 1 FROM user_sessions s
                WHERE s.user_id = u.user_id AND s.logout_at IS NULL AND s.last_seen_at >= ?
               ) AS is_online
            FROM users u
            WHERE u.deleted_at IS NULL
              AND u.user_id <> ?
              AND (u.username LIKE ? OR u.full_name LIKE ?)
              AND NOT EXISTS (
                SELECT 1 FROM user_blocks b
                WHERE b.blocker_user_id = u.user_id AND b.blocked_user_id = ?
              )
            ORDER BY u.full_name
            LIMIT 50
        """;

        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            String pattern = likePattern(query);
            stmt.setTimestamp(1, Timestamp.from(onlineSince));
            stmt.setInt(2, currentUserId);
            stmt.setString(3, pattern);
            stmt.setString(4, pattern);
            stmt.setInt(5, currentUserId);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(new DummyFriend(
                            rs.getInt("user_id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getBoolean("is_online")
                    ));
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return results;
    }

    @Override
    public Integer findUserIdByUsername(String username) {
        String sql = "SELECT user_id FROM users WHERE username = ? AND deleted_at IS NULL";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, username);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt("user_id");
                }
            }
        }
        catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    @Override
    public boolean insertFriendRequest(int senderId, int receiverId) {
        // Guard inside the SQL itself: sending is rejected when either block direction
        // exists, when the two users are already friends, or a pending request already exists
        // in the same direction (avoids duplicates from races/double UI submits).
        // friend_requests is unique per ordered pair regardless of status, so a previous
        // ACCEPTED (after unfriending) or REJECTED row for the same pair is reactivated
        // to PENDING instead of inserting a second row that would hit the unique key.
        String sql = """
                INSERT INTO friend_requests (sender_id, receiver_id, status)
                SELECT ?, ?, 'PENDING'
                WHERE NOT EXISTS (
                    SELECT 1 FROM user_blocks b
                    WHERE (b.blocker_user_id = ? AND b.blocked_user_id = ?)
                       OR (b.blocker_user_id = ? AND b.blocked_user_id = ?)
                )
                AND NOT EXISTS (
                    SELECT 1 FROM friendships f
                    WHERE f.user_low_id = LEAST(?, ?) AND f.user_high_id = GREATEST(?, ?)
                )
                AND NOT EXISTS (
                    SELECT 1 FROM friend_requests fr
                    WHERE fr.sender_id = ? AND fr.receiver_id = ? AND fr.status = 'PENDING'
                )
                ON DUPLICATE KEY UPDATE
                    status = 'PENDING',
                    responded_at = NULL,
                    created_at = CURRENT_TIMESTAMP
                """;
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, senderId);
            stmt.setInt(2, receiverId);
            stmt.setInt(3, senderId);
            stmt.setInt(4, receiverId);
            stmt.setInt(5, receiverId);
            stmt.setInt(6, senderId);
            stmt.setInt(7, senderId);
            stmt.setInt(8, receiverId);
            stmt.setInt(9, senderId);
            stmt.setInt(10, receiverId);
            stmt.setInt(11, senderId);
            stmt.setInt(12, receiverId);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean acceptFriendRequest(int requestId, int currentUserId) {
        String findSql = "SELECT fr.sender_id FROM friend_requests fr JOIN users u ON u.user_id = fr.sender_id "
                + "WHERE fr.request_id = ? AND fr.receiver_id = ? AND fr.status = 'PENDING' AND u.deleted_at IS NULL";
        String blockSql = "SELECT 1 FROM user_blocks WHERE (blocker_user_id = ? AND blocked_user_id = ?) "
                + "OR (blocker_user_id = ? AND blocked_user_id = ?)";
        String updateSql = "UPDATE friend_requests SET status = 'ACCEPTED', responded_at = CURRENT_TIMESTAMP "
                + "WHERE request_id = ? AND status = 'PENDING'";
        String insertSql = "INSERT IGNORE INTO friendships (user_low_id, user_high_id) VALUES (?, ?)";

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement findStmt = conn.prepareStatement(findSql)) {
                findStmt.setInt(1, requestId);
                findStmt.setInt(2, currentUserId);

                int senderId;
                try (ResultSet rs = findStmt.executeQuery()) {
                    if (!rs.next()) {
                        conn.rollback();
                        return false;
                    }
                    senderId = rs.getInt("sender_id");
                }

                try (PreparedStatement blockStmt = conn.prepareStatement(blockSql)) {
                    blockStmt.setInt(1, currentUserId);
                    blockStmt.setInt(2, senderId);
                    blockStmt.setInt(3, senderId);
                    blockStmt.setInt(4, currentUserId);
                    try (ResultSet blockRs = blockStmt.executeQuery()) {
                        if (blockRs.next()) {
                            conn.rollback();
                            return false;
                        }
                    }
                }

                try (PreparedStatement updateStmt = conn.prepareStatement(updateSql)) {
                    updateStmt.setInt(1, requestId);
                    if (updateStmt.executeUpdate() != 1) {
                        // Concurrent reject/accept won the race for this row.
                        conn.rollback();
                        return false;
                    }
                }

                int lowId = Math.min(senderId, currentUserId);
                int highId = Math.max(senderId, currentUserId);
                try (PreparedStatement insertStmt = conn.prepareStatement(insertSql)) {
                    insertStmt.setInt(1, lowId);
                    insertStmt.setInt(2, highId);
                    insertStmt.executeUpdate();
                }

                conn.commit();
                return true;
            }
            catch (SQLException e) {
                conn.rollback();
                e.printStackTrace();
                return false;
            }
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean rejectFriendRequest(int requestId, int currentUserId) {
        String sql = "UPDATE friend_requests SET status = 'REJECTED', responded_at = CURRENT_TIMESTAMP WHERE request_id = ? AND receiver_id = ? AND status = 'PENDING'";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, requestId);
            stmt.setInt(2, currentUserId);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean deleteFriendship(int userId1, int userId2) {
        int lowId = Math.min(userId1, userId2);
        int highId = Math.max(userId1, userId2);
        String sql = "DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, lowId);
            stmt.setInt(2, highId);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public List<DummyFriend> findBlockedUsersByUserId(int blockerId, Instant onlineSince, String nameFilter) {
        List<DummyFriend> blocked = new ArrayList<>();
        String sql = """
        SELECT u.user_id, u.username, u.full_name, u.email,
               EXISTS (
                SELECT 1 FROM user_sessions s
                WHERE s.user_id = u.user_id AND s.logout_at IS NULL AND s.last_seen_at >= ?
               ) AS is_online
            FROM user_blocks b
            JOIN users u ON u.user_id = b.blocked_user_id
            WHERE b.blocker_user_id = ? AND u.deleted_at IS NULL
              AND (u.username LIKE ? OR u.full_name LIKE ?)
            ORDER BY u.full_name
        """;
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            String pattern = likePattern(nameFilter);
            stmt.setTimestamp(1, Timestamp.from(onlineSince));
            stmt.setInt(2, blockerId);
            stmt.setString(3, pattern);
            stmt.setString(4, pattern);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    blocked.add(new DummyFriend(
                            rs.getInt("user_id"),
                            rs.getString("username"),
                            rs.getString("full_name"),
                            rs.getString("email"),
                            rs.getBoolean("is_online")
                    ));
                }
            }
        }
        catch (SQLException e) {
            e.printStackTrace();
        }
        return blocked;
    }

    @Override
    public boolean deleteUserBlock(int blockerId, int blockedId) {
        String sql = "DELETE FROM user_blocks WHERE blocker_user_id = ? AND blocked_user_id = ?";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, blockerId);
            stmt.setInt(2, blockedId);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean cancelPendingRequestsBetween(int userId1, int userId2) {
        String sql = "UPDATE friend_requests SET status = 'REJECTED', responded_at = CURRENT_TIMESTAMP "
                + "WHERE status = 'PENDING' AND ((sender_id = ? AND receiver_id = ?) OR (sender_id = ? AND receiver_id = ?))";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId1);
            stmt.setInt(2, userId2);
            stmt.setInt(3, userId2);
            stmt.setInt(4, userId1);
            stmt.executeUpdate();
            return true;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean blockUserAtomic(int blockerId, int blockedId) {
        int lowId = Math.min(blockerId, blockedId);
        int highId = Math.max(blockerId, blockedId);
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement stmt = conn.prepareStatement(
                        "DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?")) {
                    stmt.setInt(1, lowId);
                    stmt.setInt(2, highId);
                    stmt.executeUpdate();
                }
                try (PreparedStatement stmt = conn.prepareStatement(
                        "UPDATE friend_requests SET status = 'REJECTED', responded_at = CURRENT_TIMESTAMP "
                                + "WHERE status = 'PENDING' AND ((sender_id = ? AND receiver_id = ?) "
                                + "OR (sender_id = ? AND receiver_id = ?))")) {
                    stmt.setInt(1, blockerId);
                    stmt.setInt(2, blockedId);
                    stmt.setInt(3, blockedId);
                    stmt.setInt(4, blockerId);
                    stmt.executeUpdate();
                }
                try (PreparedStatement stmt = conn.prepareStatement(
                        "INSERT IGNORE INTO user_blocks (blocker_user_id, blocked_user_id) VALUES (?, ?)")) {
                    stmt.setInt(1, blockerId);
                    stmt.setInt(2, blockedId);
                    stmt.executeUpdate();
                }
                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean insertUserBlock(int blockerId, int blockedId) {
        String sql = "INSERT IGNORE INTO user_blocks (blocker_user_id, blocked_user_id) VALUES (?, ?)";
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, blockerId);
            stmt.setInt(2, blockedId);
            return stmt.executeUpdate() > 0;
        }
        catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }
}
