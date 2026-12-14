package edu.hcmus.chat.user.dao;

/**
 * Truy cập bảng {@code spam_reports}. Báo cáo chỉ hợp lệ khi người bị báo
 * cáo từng gửi ít nhất một tin nhắn trong một hội thoại mà người báo cáo
 * cũng tham gia (kể cả khi lịch sử phía báo cáo đã bị xoá/ẩn).
 */
public interface SpamReportDao {

    boolean hasMessageFromUserInSharedConversation(int reporterId, int reportedUserId);

    boolean insertReport(int reporterId, int reportedUserId);
}
