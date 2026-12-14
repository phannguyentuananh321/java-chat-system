package edu.hcmus.chat.user.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public class SpamReportDaoImplement implements SpamReportDao {

    @Override
    public boolean hasMessageFromUserInSharedConversation(int reporterId, int reportedUserId) {
        String sql = """
                SELECT 1
                FROM messages m
                JOIN conversations c ON c.conversation_id = m.conversation_id
                JOIN conversation_members reporter_member
                  ON reporter_member.conversation_id = m.conversation_id
                 AND reporter_member.user_id = ?
                 AND reporter_member.left_at IS NULL
                WHERE m.sender_id = ?
                  AND (c.is_encrypted = FALSE OR m.sent_at >= reporter_member.joined_at)
                LIMIT 1
                """;
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, reporterId);
            stmt.setInt(2, reportedUserId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public boolean insertReport(int reporterId, int reportedUserId) {
        String sql = """
                INSERT INTO spam_reports (reporter_user_id, reported_user_id)
                SELECT ?, ?
                WHERE NOT EXISTS (
                    SELECT 1 FROM spam_reports
                    WHERE reporter_user_id = ? AND reported_user_id = ? AND status = 'OPEN'
                )
                """;
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, reporterId);
            stmt.setInt(2, reportedUserId);
            stmt.setInt(3, reporterId);
            stmt.setInt(4, reportedUserId);
            if (stmt.executeUpdate() > 0) {
                return true;
            }
            // Already an OPEN report for this pair: reporting again is an
            // idempotent success (the report is already in the queue), not
            // a failure the user should be told about.
            try (PreparedStatement check = conn.prepareStatement(
                    "SELECT 1 FROM spam_reports WHERE reporter_user_id = ? AND reported_user_id = ? "
                            + "AND status = 'OPEN' LIMIT 1")) {
                check.setInt(1, reporterId);
                check.setInt(2, reportedUserId);
                try (ResultSet rs = check.executeQuery()) {
                    return rs.next();
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }
}
