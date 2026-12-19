package edu.hcmus.chat.admin.dao;

import edu.hcmus.chat.admin.model.GroupMemberRecord;
import edu.hcmus.chat.admin.model.GroupRecord;
import edu.hcmus.chat.common.model.MemberRole;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Group chats and their members (admin requirement 3).
 *
 * "Member" means someone in the group right now: rows with left_at set
 * (left or removed) and deleted users are not counted or listed.
 */
public class GroupDao {

    /**
     * @param keyword part of the group name; null or blank means no filter
     */
    public List<GroupRecord> findGroups(String keyword, GroupSortOrder sortOrder) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT c.conversation_id, c.title, c.created_at, creator.username AS creator_username, "
                        + "(SELECT COUNT(*) FROM conversation_members m JOIN users mu ON mu.user_id = m.user_id "
                        + " WHERE m.conversation_id = c.conversation_id AND m.left_at IS NULL "
                        + " AND mu.deleted_at IS NULL) AS member_count "
                        + "FROM conversations c JOIN users creator ON creator.user_id = c.created_by_user_id "
                        + "WHERE c.conversation_type = 'GROUP'");
        List<Object> parameters = new ArrayList<>();

        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND c.title LIKE ?");
            parameters.add(Database.containsPattern(keyword));
        }

        if (sortOrder == GroupSortOrder.CREATED_NEWEST) {
            sql.append(" ORDER BY c.created_at DESC, c.conversation_id DESC");
        } else {
            sql.append(" ORDER BY c.title ASC, c.conversation_id ASC");
        }

        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql.toString())) {
            Database.setParameters(statement, parameters);
            List<GroupRecord> groups = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    groups.add(new GroupRecord(
                            resultSet.getInt("conversation_id"),
                            resultSet.getString("title"),
                            resultSet.getString("creator_username"),
                            resultSet.getObject("created_at", LocalDateTime.class),
                            resultSet.getInt("member_count")));
                }
            }
            return groups;
        }
    }

    /**
     * Current members of one group, group admins first, then by name.
     */
    public List<GroupMemberRecord> findMembers(int conversationId) throws SQLException {
        String sql = "SELECT m.user_id, u.username, u.full_name, m.member_role, m.joined_at "
                + "FROM conversation_members m JOIN users u ON u.user_id = m.user_id "
                + "WHERE m.conversation_id = ? AND m.left_at IS NULL AND u.deleted_at IS NULL "
                + "ORDER BY CASE WHEN m.member_role = 'ADMIN' THEN 0 ELSE 1 END, u.full_name";
        try (Connection connection = Database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, conversationId);
            List<GroupMemberRecord> members = new ArrayList<>();
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    members.add(new GroupMemberRecord(
                            resultSet.getInt("user_id"),
                            resultSet.getString("username"),
                            resultSet.getString("full_name"),
                            MemberRole.valueOf(resultSet.getString("member_role")),
                            resultSet.getObject("joined_at", LocalDateTime.class)));
                }
            }
            return members;
        }
    }
}
