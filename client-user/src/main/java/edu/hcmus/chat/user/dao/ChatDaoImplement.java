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
        EXISTS (
            SELECT 1
            FROM conversation_members om
            JOIN user_sessions s ON s.user_id = om.user_id
            WHERE om.conversation_id = c.conversation_id
              AND om.user_id <> ?
              AND om.left_at IS NULL
              AND s.logout_at IS NULL
              AND s.last_seen_at >= ?
        ) AS is_online,
        COALESCE((
            SELECT m.content
            FROM messages m
            WHERE m.conversation_id = c.conversation_id
              AND (c.is_encrypted = FALSE OR m.sent_at >= cm.joined_at)
              AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
              AND NOT EXISTS (
                SELECT 1 FROM message_deletions md
                WHERE md.message_id = m.message_id AND md.user_id = ?
              )
            ORDER BY m.sent_at DESC, m.message_id DESC
            LIMIT 1
        ), '') AS last_message,
        COALESCE((
            SELECT DATE_FORMAT(m.sent_at, '%d/%m/%Y %H:%i')
            FROM messages m
            WHERE m.conversation_id = c.conversation_id
              AND (c.is_encrypted = FALSE OR m.sent_at >= cm.joined_at)
              AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
              AND NOT EXISTS (
                SELECT 1 FROM message_deletions md
                WHERE md.message_id = m.message_id AND md.user_id = ?
              )
            ORDER BY m.sent_at DESC, m.message_id DESC
            LIMIT 1
        ), '') AS last_time,
        COALESCE((
            SELECT m.key_version
            FROM messages m
            WHERE m.conversation_id = c.conversation_id
              AND (c.is_encrypted = FALSE OR m.sent_at >= cm.joined_at)
              AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
              AND NOT EXISTS (
                SELECT 1 FROM message_deletions md
                WHERE md.message_id = m.message_id AND md.user_id = ?
              )
            ORDER BY m.sent_at DESC, m.message_id DESC
            LIMIT 1
        ), 0) AS last_key_version,
        (
            SELECT m.nonce
            FROM messages m
            WHERE m.conversation_id = c.conversation_id
              AND (c.is_encrypted = FALSE OR m.sent_at >= cm.joined_at)
              AND (cm.history_cleared_at IS NULL OR m.sent_at > cm.history_cleared_at)
              AND NOT EXISTS (
                SELECT 1 FROM message_deletions md
                WHERE md.message_id = m.message_id AND md.user_id = ?
              )
            ORDER BY m.sent_at DESC, m.message_id DESC
            LIMIT 1
        ) AS last_nonce
    FROM conversations c
    JOIN conversation_members cm
            ON cm.conversation_id = c.conversation_id
    WHERE cm.user_id = ?
        AND cm.left_at IS NULL
    ORDER BY COALESCE(c.updated_at, c.created_at) DESC, c.conversation_id DESC
    """;

    // Visibility window: plain groups expose their full history to late
    // joiners; E2EE groups start at joined_at (the member has no old key).
    private static final String FIND_MESSAGES_SQL =
    """
    SELECT m.message_id,
            m.sender_id,
            u.full_name AS sender_name,
            m.content,
            m.key_version,
            m.nonce,
            DATE_FORMAT(m.sent_at, '%d/%m/%Y %H:%i') AS sent_time
    FROM messages m
    JOIN conversations c ON c.conversation_id = m.conversation_id
    JOIN users u ON u.user_id = m.sender_id
    JOIN conversation_members cm
            ON cm.conversation_id = m.conversation_id
        AND cm.user_id = ?
        AND cm.left_at IS NULL
    WHERE m.conversation_id = ?
        AND (c.is_encrypted = FALSE OR m.sent_at >= cm.joined_at)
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
    private static final String INSERT_ENCRYPTED_MESSAGE_SQL =
            "INSERT INTO messages (conversation_id, sender_id, content, key_version, nonce) VALUES (?, ?, ?, ?, ?)";
    private static final String TOUCH_CONVERSATION_SQL = "UPDATE conversations SET updated_at = CURRENT_TIMESTAMP WHERE conversation_id = ?";
    private static final String INSERT_GROUP_SQL = "INSERT INTO conversations (conversation_type, title, created_by_user_id) VALUES ('GROUP', ?, ?)";
    private static final String INSERT_MEMBER_SQL = "INSERT INTO conversation_members (conversation_id, user_id, member_role) VALUES (?, ?, ?)";

    @Override
    public List<DummyContact> findConversationsByUserId(int userId, java.time.Instant onlineSince) {
        List<DummyContact> contacts = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection(); PreparedStatement stmt = conn.prepareStatement(FIND_CONVERSATIONS_SQL)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, userId);
            stmt.setInt(3, userId);
            stmt.setInt(4, userId);
            stmt.setInt(5, userId);
            stmt.setTimestamp(6, Timestamp.from(onlineSince));
            stmt.setInt(7, userId);
            stmt.setInt(8, userId);
            stmt.setInt(9, userId);
            stmt.setInt(10, userId);
            stmt.setInt(11, userId);

            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    contacts.add(new DummyContact(
                        rs.getInt("conversation_id"),
                        rs.getString("display_name"),
                        rs.getString("last_message"),
                        rs.getString("last_time"),
                        rs.getBoolean("is_group"),
                        rs.getBoolean("is_online"),
                        rs.getInt("unread_count"),
                        rs.getInt("other_user_id"),
                        rs.getString("last_nonce") != null,
                        rs.getInt("last_key_version"),
                        rs.getString("last_nonce")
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
                    String nonce = rs.getString("nonce");
                    messages.add(new DummyMessage(
                        rs.getLong("message_id"),
                        senderId,
                        isMe ? "Tôi" : rs.getString("sender_name"),
                        rs.getString("content"),
                        rs.getString("sent_time"),
                        isMe,
                        nonce != null,
                        rs.getInt("key_version"),
                        nonce
                    ));
                }
            }

            // This conversation was just viewed: mark as read so the unread count returns to 0.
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
                        "SELECT c.is_encrypted FROM conversation_members cm "
                                + "JOIN conversations c ON c.conversation_id = cm.conversation_id "
                                + "WHERE cm.conversation_id = ? AND cm.user_id = ? AND cm.left_at IS NULL")) {
                    membership.setInt(1, conversationId);
                    membership.setInt(2, senderId);
                    try (ResultSet rs = membership.executeQuery()) {
                        if (!rs.next() || rs.getBoolean(1)) {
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

                // The UNIQUE KEY (direct_user_low_id, direct_user_high_id) guarantees
                // two concurrent calls cannot create two conversations for the same pair.
                // ON DUPLICATE KEY UPDATE ... LAST_INSERT_ID(conversation_id)
                // so the losing request waits for the winner's commit
                // and receives the existing conversation id, instead of a SELECT
                // inside a stale snapshot not seeing the just-created row.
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
                    m.message_id, m.sender_id, su.full_name AS sender_name, m.content, m.key_version, m.nonce,
                    DATE_FORMAT(m.sent_at, '%d/%m/%Y %H:%i') AS sent_time
                FROM messages m
                JOIN conversations c ON c.conversation_id = m.conversation_id
                JOIN conversation_members cm
                  ON cm.conversation_id = m.conversation_id AND cm.user_id = ? AND cm.left_at IS NULL
                JOIN users su ON su.user_id = m.sender_id
                WHERE (? IS NULL OR m.conversation_id = ?)
                  AND m.content LIKE ?
                  AND (c.is_encrypted = FALSE OR m.sent_at >= cm.joined_at)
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
                    String hitNonce = rs.getString("nonce");
                    hits.add(new edu.hcmus.chat.user.service.ChatService.MessageSearchHit(
                            rs.getInt("conversation_id"),
                            rs.getString("conversation_name"),
                            rs.getLong("message_id"),
                            senderId,
                            senderId == userId ? "Tôi" : rs.getString("sender_name"),
                            rs.getString("content"),
                            rs.getString("sent_time"),
                            senderId == userId,
                            hitNonce != null,
                            rs.getInt("key_version"),
                            hitNonce
                    ));
                }
            }
        } catch (SQLException e) {
            System.err.println("Lỗi tìm kiếm tin nhắn: " + e.getMessage());
            e.printStackTrace();
        }
        return hits;
    }

    @Override
    public EncryptionInfo findEncryptionInfo(int conversationId) {
        String sql = "SELECT is_encrypted, current_key_version FROM conversations WHERE conversation_id = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return new EncryptionInfo(rs.getBoolean("is_encrypted"),
                            rs.getInt("current_key_version"));
                }
            }
        } catch (SQLException e) {
            System.err.println("Lỗi đọc trạng thái mã hoá hội thoại: " + e.getMessage());
            e.printStackTrace();
        }
        return new EncryptionInfo(false, 0);
    }

    @Override
    public String findPublicKeyByUserId(int userId) {
        String sql = "SELECT public_key FROM users WHERE user_id = ? AND deleted_at IS NULL";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi đọc public key: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    @Override
    public String findWrappedGroupKey(int conversationId, int userId, int keyVersion) {
        String sql = "SELECT encrypted_group_key FROM conversation_member_keys "
                + "WHERE conversation_id = ? AND user_id = ? AND key_version = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, conversationId);
            stmt.setInt(2, userId);
            stmt.setInt(3, keyVersion);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi đọc khoá nhóm đã bọc: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    @Override
    public boolean insertEncryptedMessage(int conversationId, int senderId, String ciphertextBase64,
                                          int keyVersion, String nonceBase64) {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                if (!isActiveMember(conn, conversationId, senderId)) {
                    conn.rollback();
                    return false;
                }
                try (PreparedStatement encStmt = conn.prepareStatement(
                        "SELECT is_encrypted, current_key_version FROM conversations WHERE conversation_id = ?")) {
                    encStmt.setInt(1, conversationId);
                    try (ResultSet rs = encStmt.executeQuery()) {
                        if (!rs.next() || !rs.getBoolean(1) || rs.getInt(2) != keyVersion) {
                            conn.rollback();
                            return false;
                        }
                    }
                }
                try (PreparedStatement stmt = conn.prepareStatement(INSERT_ENCRYPTED_MESSAGE_SQL)) {
                    stmt.setInt(1, conversationId);
                    stmt.setInt(2, senderId);
                    stmt.setString(3, ciphertextBase64);
                    stmt.setInt(4, keyVersion);
                    stmt.setString(5, nonceBase64);
                    if (stmt.executeUpdate() == 0) {
                        conn.rollback();
                        return false;
                    }
                }
                try (PreparedStatement touch = conn.prepareStatement(TOUCH_CONVERSATION_SQL)) {
                    touch.setInt(1, conversationId);
                    touch.executeUpdate();
                }
                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi gửi tin nhắn mã hoá: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi gửi tin nhắn mã hoá: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean createEncryptedGroupConversation(String groupName, int creatorId,
                                                    List<Integer> memberIds,
                                                    java.util.Map<Integer, String> wrappedKeyByUserId) {
        java.util.Set<Integer> members = new java.util.LinkedHashSet<>();
        if (memberIds != null) {
            for (Integer id : memberIds) {
                if (id != null && id != creatorId) {
                    members.add(id);
                }
            }
        }
        var expectedKeyOwners = new java.util.HashSet<>(members);
        expectedKeyOwners.add(creatorId);
        if (wrappedKeyByUserId == null || !wrappedKeyByUserId.keySet().equals(expectedKeyOwners)) {
            // Every member (creator included) must receive the group key;
            // a crafted call omitting someone would strand them silently.
            return false;
        }
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int conversationId;
                try (PreparedStatement stmt = conn.prepareStatement(
                        "INSERT INTO conversations (conversation_type, title, created_by_user_id, "
                                + "is_encrypted, current_key_version) VALUES ('GROUP', ?, ?, TRUE, 1)",
                        Statement.RETURN_GENERATED_KEYS)) {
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

                try (PreparedStatement stmt = conn.prepareStatement(
                        "INSERT INTO conversation_member_keys "
                                + "(conversation_id, user_id, key_version, encrypted_group_key) VALUES (?, ?, 1, ?)")) {
                    for (var entry : wrappedKeyByUserId.entrySet()) {
                        stmt.setInt(1, conversationId);
                        stmt.setInt(2, entry.getKey());
                        stmt.setString(3, entry.getValue());
                        stmt.addBatch();
                    }
                    stmt.executeBatch();
                }

                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi tạo nhóm mã hoá: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi tạo nhóm mã hoá: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean renameGroup(int conversationId, int actorId, String newTitle) {
        String sql = "UPDATE conversations c "
                + "JOIN conversation_members cm ON cm.conversation_id = c.conversation_id "
                + "AND cm.user_id = ? AND cm.left_at IS NULL "
                + "SET c.title = ? WHERE c.conversation_id = ? AND c.conversation_type = 'GROUP'";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, actorId);
            stmt.setString(2, newTitle);
            stmt.setInt(3, conversationId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            System.err.println("Lỗi đổi tên nhóm: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean addGroupMembers(int conversationId, int actorId, List<Integer> newUserIds,
                                   java.util.Map<Integer, String> wrappedKeysForNewVersion) {
        java.util.Set<Integer> targets = new java.util.LinkedHashSet<>();
        if (newUserIds != null) {
            for (Integer id : newUserIds) {
                if (id != null && id != actorId) {
                    targets.add(id);
                }
            }
        }
        if (targets.isEmpty()) {
            return false;
        }
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                if (!isActiveMember(conn, conversationId, actorId)) {
                    conn.rollback();
                    return false;
                }
                try (PreparedStatement typeStmt = conn.prepareStatement(
                        "SELECT conversation_type FROM conversations WHERE conversation_id = ?")) {
                    typeStmt.setInt(1, conversationId);
                    try (ResultSet rs = typeStmt.executeQuery()) {
                        if (!rs.next() || !"GROUP".equals(rs.getString(1))) {
                            conn.rollback();
                            return false;
                        }
                    }
                }
                if (!allUsersExist(conn, targets)) {
                    conn.rollback();
                    return false;
                }

                // Conditional assignments must precede left_at = NULL (assignments
                // see already-updated values): rejoining resets role/read state,
                // while re-adding an already-active member is a no-op that keeps
                // their original joined_at (and thus their visible E2EE history).
                try (PreparedStatement stmt = conn.prepareStatement(
                        "INSERT INTO conversation_members (conversation_id, user_id, member_role) VALUES (?, ?, 'MEMBER') "
                                + "ON DUPLICATE KEY UPDATE "
                                + "joined_at = IF(left_at IS NULL, joined_at, CURRENT_TIMESTAMP), "
                                + "member_role = IF(left_at IS NULL, member_role, 'MEMBER'), "
                                + "last_read_at = IF(left_at IS NULL, last_read_at, NULL), "
                                + "left_at = NULL")) {
                    for (Integer targetId : targets) {
                        stmt.setInt(1, conversationId);
                        stmt.setInt(2, targetId);
                        stmt.addBatch();
                    }
                    stmt.executeBatch();
                }

                if (isEncryptedLocked(conn, conversationId)) {
                    if (wrappedKeysForNewVersion == null || wrappedKeysForNewVersion.isEmpty()
                            || !rotateGroupKeyLocked(conn, conversationId, wrappedKeysForNewVersion)) {
                        conn.rollback();
                        return false;
                    }
                }

                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi thêm thành viên nhóm: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi thêm thành viên nhóm: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean setGroupMemberAdmin(int conversationId, int actorId, int targetUserId, boolean admin) {
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Khoá dòng hội thoại trước mọi kiểm tra quyền để hai thao tác
                // đổi quyền đồng thời được tuần tự hoá, không cùng qua kiểm tra
                // trên snapshot cũ rồi đồng thời hạ quyền admin cuối cùng.
                if (!lockConversationRow(conn, conversationId)) {
                    conn.rollback();
                    return false;
                }
                if (!isGroupAdmin(conn, conversationId, actorId)) {
                    conn.rollback();
                    return false;
                }
                String targetRole = findActiveMemberRole(conn, conversationId, targetUserId);
                if (targetRole == null) {
                    conn.rollback();
                    return false;
                }
                if (!admin && "ADMIN".equals(targetRole) && countActiveAdmins(conn, conversationId) <= 1) {
                    conn.rollback();
                    return false;
                }
                int updated;
                try (PreparedStatement stmt = conn.prepareStatement(
                        "UPDATE conversation_members SET member_role = ? "
                                + "WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL")) {
                    stmt.setString(1, admin ? "ADMIN" : "MEMBER");
                    stmt.setInt(2, conversationId);
                    stmt.setInt(3, targetUserId);
                    updated = stmt.executeUpdate();
                }
                if (updated == 0) {
                    conn.rollback();
                    return false;
                }
                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi gán quyền admin nhóm: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi gán quyền admin nhóm: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean removeGroupMember(int conversationId, int actorId, int targetUserId,
                                     java.util.Map<Integer, String> wrappedKeysForNewVersion) {
        if (targetUserId == actorId) {
            return false;
        }
        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                if (!lockConversationRow(conn, conversationId)) {
                    conn.rollback();
                    return false;
                }
                if (!isGroupAdmin(conn, conversationId, actorId)) {
                    conn.rollback();
                    return false;
                }
                int updated;
                try (PreparedStatement stmt = conn.prepareStatement(
                        "UPDATE conversation_members SET left_at = CURRENT_TIMESTAMP "
                                + "WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL")) {
                    stmt.setInt(1, conversationId);
                    stmt.setInt(2, targetUserId);
                    updated = stmt.executeUpdate();
                }
                if (updated == 0) {
                    conn.rollback();
                    return false;
                }
                if (countActiveAdmins(conn, conversationId) == 0) {
                    // Không bao giờ để nhóm mất hết ADMIN đang hoạt động.
                    conn.rollback();
                    return false;
                }

                if (isEncryptedLocked(conn, conversationId)) {
                    if (wrappedKeysForNewVersion == null || wrappedKeysForNewVersion.isEmpty()
                            || !rotateGroupKeyLocked(conn, conversationId, wrappedKeysForNewVersion)) {
                        conn.rollback();
                        return false;
                    }
                }

                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                System.err.println("Lỗi xoá thành viên nhóm: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi kết nối khi xoá thành viên nhóm: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public List<GroupMemberView> findGroupMembers(int conversationId) {
        String sql = "SELECT u.user_id, u.username, u.full_name, cm.member_role "
                + "FROM conversation_members cm JOIN users u ON u.user_id = cm.user_id "
                + "WHERE cm.conversation_id = ? AND cm.left_at IS NULL AND u.deleted_at IS NULL "
                + "ORDER BY (cm.member_role = 'ADMIN') DESC, cm.joined_at, u.user_id";
        List<GroupMemberView> members = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    members.add(new GroupMemberView(rs.getInt("user_id"), rs.getString("username"),
                            rs.getString("full_name"), rs.getString("member_role")));
                }
            }
        } catch (SQLException e) {
            System.err.println("Lỗi tải thành viên nhóm: " + e.getMessage());
            e.printStackTrace();
        }
        return members;
    }

    private static boolean isActiveMember(Connection conn, int conversationId, int userId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL")) {
            stmt.setInt(1, conversationId);
            stmt.setInt(2, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean lockConversationRow(Connection conn, int conversationId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT 1 FROM conversations WHERE conversation_id = ? FOR UPDATE")) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static String findActiveMemberRole(Connection conn, int conversationId, int userId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT member_role FROM conversation_members "
                        + "WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL")) {
            stmt.setInt(1, conversationId);
            stmt.setInt(2, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static int countActiveAdmins(Connection conn, int conversationId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT COUNT(*) FROM conversation_members "
                        + "WHERE conversation_id = ? AND member_role = 'ADMIN' AND left_at IS NULL")) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static boolean isGroupAdmin(Connection conn, int conversationId, int userId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ? "
                        + "AND member_role = 'ADMIN' AND left_at IS NULL")) {
            stmt.setInt(1, conversationId);
            stmt.setInt(2, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean allUsersExist(Connection conn, java.util.Set<Integer> userIds) throws SQLException {
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < userIds.size(); i++) {
            if (i > 0) {
                placeholders.append(", ");
            }
            placeholders.append("?");
        }
        String sql = "SELECT COUNT(*) FROM users WHERE user_id IN (" + placeholders + ") AND deleted_at IS NULL";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            int index = 1;
            for (Integer id : userIds) {
                stmt.setInt(index++, id);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() && rs.getInt(1) == userIds.size();
            }
        }
    }

    /**
     * Rotates the group key inside the current transaction: bumps the version, updates
     * the conversation, and stores the new wrapped key for exactly the active member set.
     * Returns false (so the caller rolls back) if the wrapped-key set does not match.
     */
    private static boolean isEncryptedLocked(Connection conn, int conversationId) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT is_encrypted FROM conversations WHERE conversation_id = ? FOR UPDATE")) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private boolean rotateGroupKeyLocked(Connection conn, int conversationId,
                                         java.util.Map<Integer, String> wrappedKeysForNewVersion) throws SQLException {
        int currentVersion;
        boolean encrypted;
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT is_encrypted, current_key_version FROM conversations WHERE conversation_id = ? FOR UPDATE")) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                encrypted = rs.getBoolean("is_encrypted");
                currentVersion = rs.getInt("current_key_version");
            }
        }
        if (!encrypted) {
            return wrappedKeysForNewVersion.isEmpty();
        }

        List<Integer> activeMembers = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT user_id FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL")) {
            stmt.setInt(1, conversationId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    activeMembers.add(rs.getInt(1));
                }
            }
        }
        if (!wrappedKeysForNewVersion.keySet().equals(new java.util.HashSet<>(activeMembers))) {
            return false;
        }

        int newVersion = currentVersion + 1;
        try (PreparedStatement stmt = conn.prepareStatement(
                "UPDATE conversations SET current_key_version = ? WHERE conversation_id = ?")) {
            stmt.setInt(1, newVersion);
            stmt.setInt(2, conversationId);
            stmt.executeUpdate();
        }
        try (PreparedStatement stmt = conn.prepareStatement(
                "INSERT INTO conversation_member_keys "
                        + "(conversation_id, user_id, key_version, encrypted_group_key) VALUES (?, ?, ?, ?)")) {
            for (var entry : wrappedKeysForNewVersion.entrySet()) {
                stmt.setInt(1, conversationId);
                stmt.setInt(2, entry.getKey());
                stmt.setInt(3, newVersion);
                stmt.setString(4, entry.getValue());
                stmt.addBatch();
            }
            stmt.executeBatch();
        }
        return true;
    }

    private static void addMemberBatch(PreparedStatement stmt, int conversationId, int userId, String role) throws SQLException {
        stmt.setInt(1, conversationId);
        stmt.setInt(2, userId);
        stmt.setString(3, role);
        stmt.addBatch();
    }
}