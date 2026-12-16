package edu.hcmus.chat.user.dao;

/**
 * Accesses the {@code spam_reports} table. A report is valid only when the reported user
 * has sent at least one message in a conversation the reporter also participates in
 * (even if the reporter's own history was cleared/hidden).
 */
public interface SpamReportDao {

    boolean hasMessageFromUserInSharedConversation(int reporterId, int reportedUserId);

    boolean insertReport(int reporterId, int reportedUserId);
}
