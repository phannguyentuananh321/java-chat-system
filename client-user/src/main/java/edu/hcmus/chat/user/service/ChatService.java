package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.ui.DummyUserData;

import java.util.List;

/**
 * Conversation and messaging service contract for the User subsystem.
 */
public interface ChatService {

    List<DummyUserData.DummyContact> getConversations();

    List<DummyUserData.DummyMessage> getMessages(int conversationId);

    /**
     * Sends a message; returns false when the message was not stored
     * (rejected membership, missing group key, DB failure) so the UI can
     * keep the draft and tell the user instead of silently dropping it.
     */
    boolean sendMessage(int conversationId, String content);

    /**
     * Creates a group in the mode the user explicitly chose at creation time.
     * The mode is persisted as group metadata and never changes afterwards:
     * an E2EE choice fails outright when any member has no public key (no
     * silent downgrade to plaintext), a plain choice always stays plain.
     *
     * @param encryptedGroup true for end-to-end encrypted, false for plain
     *                       (server-readable) group chat
     */
    boolean createGroup(String groupName, List<Integer> memberIds, boolean encryptedGroup);

    /**
     * Opens (or creates if needed) the 1-1 conversation with the other user.
     *
     * @return the conversation_id, or 0 if the other account does not exist/was
     *         deleted, or is the current account itself
     * @throws IllegalStateException if the login session is unverified
     */
    int createOrOpenDirectConversation(int otherUserId);

    /** Clears the conversation's visible history for the current user. */
    boolean clearHistory(int conversationId);

    /** Deletes the selected messages from the current user's view. */
    boolean deleteMessages(int conversationId, List<Long> messageIds);

    /**
     * Searches messages visible to the current user for a substring.
     *
     * @param conversationId null to search across all conversations
     */
    List<MessageSearchHit> searchMessages(String query, Integer conversationId);

    boolean renameGroup(int conversationId, String newName);

    boolean addGroupMembers(int conversationId, List<Integer> newUserIds);

    boolean setGroupMemberAdmin(int conversationId, int targetUserId, boolean admin);

    boolean removeGroupMember(int conversationId, int targetUserId);

    List<GroupMemberInfo> getGroupMembers(int conversationId);

    record GroupMemberInfo(int userId, String username, String fullName, String memberRole) {
    }

    record MessageSearchHit(
            int conversationId,
            String conversationName,
            long messageId,
            int senderId,
            String senderName,
            String content,
            String timestamp,
            boolean isMe,
            boolean encrypted,
            int keyVersion,
            String nonce
    ) {
        public MessageSearchHit(int conversationId, String conversationName, long messageId,
                                int senderId, String senderName, String content,
                                String timestamp, boolean isMe) {
            this(conversationId, conversationName, messageId, senderId, senderName,
                    content, timestamp, isMe, false, 0, null);
        }
    }
}
