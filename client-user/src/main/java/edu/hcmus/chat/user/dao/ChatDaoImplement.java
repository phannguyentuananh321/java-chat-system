package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.sql.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class ChatDaoImplement implements ChatDao {
    private static final String FIND_CONVERSATIONS_SQL = 
    """
    SELECT c.conversation_id,
        COALESCE(
            CASE
                WHEN c.conversation_type = 'GROUP' THEN c.title
                ELSE (
                    SELECT u.full_name
                    FROM conversation_members cm2
                    JOIN users u ON u.user_id = cm2.user_id
                    WHERE cm2.conversation_id = c.conversation_id
                        AND cm2.user_id <> ?
                        AND cm2.left_at IS NULL
                    LIMIT 1
                )
            END,
            'Người dùng'
        ) AS display_name,
        (c.conversation_type = 'GROUP') AS is_group,
        CASE WHEN c.conversation_type = 'GROUP' THEN 0
             ELSE COALESCE((
                SELECT cm2.user_id
                FROM conversation_members cm2
                WHERE cm2.conversation_id = c.conversation_id
                  AND cm2.user_id <> ?
                  AND cm2.left_at IS NULL
                LIMIT 1
             ), 0)
        END AS other_user_id,
        COALESCE((
            SELECT COUNT(*)
            FROM messages um
            WHERE um.conversation_id = c.conversation_id
              AND um.sender_id <> ?
              AND ((cm.last_read_at IS NULL AND um.sent_at >= cm.joined_at)
                   OR um.sent_at > cm.last_read_at)
              AND (cm.history_cleared_at IS NULL OR um.sent_at > cm.history_cleared_at)
              AND NOT EXISTS (
                SELECT 1 FROM message_deletions md
                WHERE md.message_id = um.message_id AND md.user_id = ?
              )
        ), 0) AS unread_count,
        COALESCE((
            SELECT m.content
            FROM messages m
            WHERE m.conversation_id = c.conversation_id
              AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
            ORDER BY m.sent_at DESC, m.message_id DESC
            LIMIT 1
        ), '') AS last_message,
        COALESCE((
            SELECT DATE_FORMAT(m.sent_at, '%d/%m/%Y %H:%i')
            FROM messages m
            WHERE m.conversation_id = c.conversation_id
              AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
            ORDER BY m.sent_at DESC, m.message_id DESC
            LIMIT 1
        ), '') AS last_time
    FROM conversations c
    JOIN conversation_members cm
            ON cm.conversation_id = c.conversation_id
    WHERE cm.user_id = ?
        AND cm.left_at IS NULL
    ORDER BY COALESCE(c.updated_at, c.created_at) DESC, c.conversation_id DESC
    """;

    private static final String FIND_MESSAGES_SQL = 
    """
    SELECT m.message_id,
            m.sender_id,
            u.full_name AS sender_name,
            m.content,
            DATE_FORMAT(m.sent_at, '%d/%m/%Y %H:%i') AS sent_time
    FROM messages m
    JOIN users u ON u.user_id = m.sender_id
    JOIN conversation_members cm
            ON cm.conversation_id = m.conversation_id
        AND cm.user_id = ?
    WHERE m.conversation_id = ?
        AND m.sent_at >= cm.joined_at
        AND (cm.left_at IS NULL OR m.sent_at <= cm.left_at)
        AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
        AND NOT EXISTS (
            SELECT 1
            FROM message_deletions md
            WHERE md.message_id = m.message_id
            AND md.user_id = ?
        )
    ORDER BY m.sent_at ASC, m.message_id ASC
    """;
    
    private static final String INSERT_MESSAGE_SQL = "INSERT INTO messages (conversation_id, sender_id, content) VALUES (?, ?, ?)";
    private static final String TOUCH_CONVERSATION_SQL = "UPDATE conversations SET updated_at = CURRENT_TIMESTAMP WHERE conversation_id = ?";
    private static final String INSERT_GROUP_SQL = "INSERT INTO conversations (conversation_type, title, created_by_user_id) VALUES ('GROUP', ?, ?)";
    private static final String INSERT_MEMBER_SQL = "INSERT INTO conversation_members (conversation_id, user_id, member_role) VALUES (?, ?, ?)";

    @Override
    public List<DummyContact> findConversationsByUserId(int userId) {
        List<DummyContact> contacts = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(FIND_CONVERSATIONS_SQL)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, userId);
            stmt.setInt(3, userId);
            stmt.setInt(4, userId);
            stmt.setInt(5, userId);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    contacts.add(new DummyContact(
                        rs.getInt("conversation_id"),
                        rs.getString("display_name"),
                        rs.getString("last_message"),
                        rs.getString("last_time"),
                        rs.getBoolean("is_group"),
                        false,
                        rs.getInt("unread_count"),
                        rs.getInt("other_user_id")
                    ));
                }
            }
        }
        catch (SQLException e) {
            System.err.println("Lỗi tải danh sách hội thoại: " + e.getMessage());
            e.printStackTrace();
        }
        return contacts;
    }

    @Override
    public List<DummyMessage> findMessagesByConversationId(int conversationId, int userId) {
        List<DummyMessage> messages = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(FIND_MESSAGES_SQL)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, conversationId);
            stmt.setInt(3, userId);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    int senderId = rs.getInt("sender_id");
                    boolean isMe = senderId == userId;
                    messages.add(new DummyMessage(
                        rs.getLong("message_id"),
                        senderId,
                        isMe ? "Tôi" : rs.getString("sender_name"),
                        rs.getString("content"),
                        rs.getString("sent_time"),
                        isMe
                    ));
                }
            }

            // Đã xem hội thoại này: đánh dấu đã đọc để bộ đếm chưa đọc về 0.
            try (PreparedStatement markRead = conn.prepareStatement(
                    "UPDATE conversation_members SET last_read_at = CURRENT_TIMESTAMP "
                            + "WHERE conversation_id = ? AND user_id = ?")) {
                markRead.setInt(1, conversationId);
                markRead.setInt(2, userId);
                markRead.executeUpdate();
            }
        } catch (SQLException e) {
            System.err.println("Lỗi tải tin nhắn: " + e.getMessage());
            e.printStackTrace();
        }
        return messages;
    }

    @Override
    public boolean insertMessage(int conversationId, int senderId, String content) {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement membership = conn.prepareStatement(
                        "SELECT 1 FROM conversation_members "
                                + "WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL")) {
                    membership.setInt(1, conversationId);
                    membership.setInt(2, senderId);
                    try (ResultSet rs = membership.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return false;
                        }
                    }
                }

                try (PreparedStatement stmt = conn.prepareStatement(INSERT_MESSAGE_SQL)) {
                    stmt.setInt(1, conversationId);
                    stmt.setInt(2, senderId);
                    stmt.setString(3, content);
                    if (stmt.executeUpdate() == 0) {
                        conn.rollback();
                        return false;
                    }
                }

                try (PreparedStatement stmt = conn.prepareStatement(TOUCH_CONVERSATION_SQL)) {
                    stmt.setInt(1, conversationId);
                    stmt.executeUpdate();
                }

                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi gửi tin nhắn: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi gửi tin nhắn: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean createGroupConversation(String groupName, int creatorId, List<Integer> memberIds) {
        Set<Integer> members = new LinkedHashSet<>();
        if (memberIds != null) {
            for (Integer id : memberIds) {
                if (id != null && id != creatorId) {
                    members.add(id);
                }
            }
        }

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int conversationId;
                try (PreparedStatement stmt = conn.prepareStatement(INSERT_GROUP_SQL, Statement.RETURN_GENERATED_KEYS)) {
                    stmt.setString(1, groupName);
                    stmt.setInt(2, creatorId);
                    stmt.executeUpdate();
                    
                    try (ResultSet keys = stmt.getGeneratedKeys()) {
                        if (!keys.next()) {
                            conn.rollback();
                            return false;
                        }
                        conversationId = keys.getInt(1);
                    }
                }

                try (PreparedStatement stmt = conn.prepareStatement(INSERT_MEMBER_SQL)) {
                    addMemberBatch(stmt, conversationId, creatorId, "ADMIN");
                    for (Integer memberId : members) {
                        addMemberBatch(stmt, conversationId, memberId, "MEMBER");
                    }
                    stmt.executeBatch();
                }

                conn.commit();
                return true;
            }
            catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi tạo nhóm: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        }
        catch (SQLException e) {
            System.err.println("Lỗi kết nối khi tạo nhóm: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public int createOrOpenDirectConversation(int userAId, int userBId) {
        if (userAId == userBId) {
            return 0;
        }
        int lowId = Math.min(userAId, userBId);
        int highId = Math.max(userAId, userBId);

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement existing = conn.prepareStatement(
                        "SELECT COUNT(*) FROM users WHERE user_id IN (?, ?) AND deleted_at IS NULL")) {
                    existing.setInt(1, lowId);
                    existing.setInt(2, highId);
                    try (ResultSet rs = existing.executeQuery()) {
                        if (!rs.next() || rs.getInt(1) != 2) {
                            conn.rollback();
                            return 0;
                        }
                    }
                }

                // UNIQUE KEY (direct_user_low_id, direct_user_high_id) bảo đảm
                // hai lần gọi đồng thời không tạo hai hội thoại trùng cặp.
                // ON DUPLICATE KEY UPDATE ... LAST_INSERT_ID(conversation_id)
                // khiến request thua đua chờ được commit của request thắng
                // rồi nhận đúng id của hội thoại đã tồn tại, thay vì SELECT
                // trong snapshot cũ không nhìn thấy dòng vừa tạo.
                int conversationId;
                try (PreparedStatement insert = conn.prepareStatement(
                        "INSERT INTO conversations "
                                + "(conversation_type, created_by_user_id, direct_user_low_id, direct_user_high_id) "
                                + "VALUES ('DIRECT', ?, ?, ?) "
                                + "ON DUPLICATE KEY UPDATE conversation_id = LAST_INSERT_ID(conversation_id)")) {
                    insert.setInt(1, userAId);
                    insert.setInt(2, lowId);
                    insert.setInt(3, highId);
                    insert.executeUpdate();
                    try (ResultSet rs = conn.createStatement().executeQuery("SELECT LAST_INSERT_ID()")) {
                        if (!rs.next() || rs.getLong(1) <= 0) {
                            conn.rollback();
                            return 0;
                        }
                        conversationId = rs.getInt(1);
                    }
                }

                try (PreparedStatement member = conn.prepareStatement(
                        "INSERT IGNORE INTO conversation_members (conversation_id, user_id, member_role) VALUES (?, ?, ?)")) {
                    addMemberBatch(member, conversationId, lowId, "MEMBER");
                    addMemberBatch(member, conversationId, highId, "MEMBER");
                    member.executeBatch();
                }

                conn.commit();
                return conversationId;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi mở hội thoại trực tiếp: " + e.getMessage());
                e.printStackTrace();
                return 0;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi mở hội thoại trực tiếp: " + e.getMessage());
            e.printStackTrace();
            return 0;
        }
    }

    @Override
    public List<Integer> findMemberUserIds(int conversationId) {
        String sql = "SELECT user_id FROM conversation_members "
                + "WHERE conversation_id = ? AND left_at IS NULL ORDER BY joined_at, user_id";
        List<Integer> members = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    members.add(rs.getInt(1));
                }
            }
        } catch (SQLException e) {
            System.err.println("Lỗi tải thành viên hội thoại: " + e.getMessage());
            e.printStackTrace();
        }
        return members;
    }

    @Override
    public boolean clearHistory(int conversationId, int userId) {
        String sql = "UPDATE conversation_members SET history_cleared_at = CURRENT_TIMESTAMP "
                + "WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, conversationId);
            stmt.setInt(2, userId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            System.err.println("Lỗi xoá lịch sử hội thoại: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean deleteSelectedMessages(int conversationId, int userId, List<Long> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return false;
        }
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < messageIds.size(); i++) {
            if (i > 0) {
                placeholders.append(", ");
            }
            placeholders.append("?");
        }
        String sql = "INSERT IGNORE INTO message_deletions (message_id, user_id, deleted_at) "
                + "SELECT m.message_id, ?, CURRENT_TIMESTAMP "
                + "FROM messages m "
                + "JOIN conversation_members cm ON cm.conversation_id = m.conversation_id AND cm.user_id = ? "
                + "WHERE m.conversation_id = ? AND m.message_id IN (" + placeholders + ")";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, userId);
            stmt.setInt(3, conversationId);
            for (int i = 0; i < messageIds.size(); i++) {
                stmt.setLong(4 + i, messageIds.get(i));
            }
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            System.err.println("Lỗi xoá tin nhắn đã chọn: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public List<edu.hcmus.chat.user.service.ChatService.MessageSearchHit> searchMessages(
            int userId, String query, Integer conversationId) {
        List<edu.hcmus.chat.user.service.ChatService.MessageSearchHit> hits = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return hits;
        }
        String pattern = "%" + query.trim()
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String sql = """
                SELECT c.conversation_id,
                    CASE WHEN c.conversation_type = 'GROUP' THEN c.title
                         ELSE (SELECT u.full_name
                               FROM conversation_members cm2
                               JOIN users u ON u.user_id = cm2.user_id
                               WHERE cm2.conversation_id = c.conversation_id
                                 AND cm2.user_id <> ?
                                 AND cm2.left_at IS NULL
                               LIMIT 1)
                    END AS conversation_name,
                    m.message_id, m.sender_id, su.full_name AS sender_name, m.content,
                    DATE_FORMAT(m.sent_at, '%d/%m/%Y %H:%i') AS sent_time
                FROM messages m
                JOIN conversations c ON c.conversation_id = m.conversation_id
                JOIN conversation_members cm
                  ON cm.conversation_id = m.conversation_id AND cm.user_id = ?
                JOIN users su ON su.user_id = m.sender_id
                WHERE (? IS NULL OR m.conversation_id = ?)
                  AND m.content LIKE ?
                  AND m.sent_at >= cm.joined_at
                  AND (cm.left_at IS NULL OR m.sent_at <= cm.left_at)
                  AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
                  AND NOT EXISTS (
                    SELECT 1 FROM message_deletions md
                    WHERE md.message_id = m.message_id AND md.user_id = ?
                  )
                ORDER BY m.sent_at DESC, m.message_id DESC
                LIMIT 100
                """;
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, userId);
            if (conversationId == null) {
                stmt.setNull(3, java.sql.Types.INTEGER);
                stmt.setNull(4, java.sql.Types.INTEGER);
            } else {
                stmt.setInt(3, conversationId);
                stmt.setInt(4, conversationId);
            }
            stmt.setString(5, pattern);
            stmt.setInt(6, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    int senderId = rs.getInt("sender_id");
                    hits.add(new edu.hcmus.chat.user.service.ChatService.MessageSearchHit(
                            rs.getInt("conversation_id"),
                            rs.getString("conversation_name"),
                            rs.getLong("message_id"),
                            senderId,
                            senderId == userId ? "Tôi" : rs.getString("sender_name"),
                            rs.getString("content"),
                            rs.getString("sent_time"),
                            senderId == userId
                    ));
                }
            }
        } catch (SQLException e) {
            System.err.println("Lỗi tìm kiếm tin nhắn: " + e.getMessage());
            e.printStackTrace();
        }
        return hits;
    }

    private static void addMemberBatch(PreparedStatement stmt, int conversationId, int userId, String role) throws SQLException {
        stmt.setInt(1, conversationId);
        stmt.setInt(2, userId);
        stmt.setString(3, role);
        stmt.addBatch();
    }
}