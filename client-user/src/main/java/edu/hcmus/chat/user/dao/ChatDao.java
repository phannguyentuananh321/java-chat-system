package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.util.List;

public interface ChatDao {
    List<DummyContact> findConversationsByUserId(int userId, java.time.Instant onlineSince);
    List<DummyMessage> findMessagesByConversationId(int conversationId, int userId);
    boolean insertMessage(int conversationId, int senderId, String content);
    boolean createGroupConversation(String groupName, int creatorId, List<Integer> memberIds);

    boolean createEncryptedGroupConversation(String groupName, int creatorId, List<Integer> memberIds,
                                             java.util.Map<Integer, String> wrappedKeyByUserId);

    /**
     * Opens the existing 1-1 conversation between two users, or creates one if none exists.
     *
     * @return the conversation_id, or 0 if either account
     *         does not exist/was deleted, or both users are the same
     */
    int createOrOpenDirectConversation(int userAId, int userBId);

    List<Integer> findMemberUserIds(int conversationId);

    boolean clearHistory(int conversationId, int userId);

    boolean deleteSelectedMessages(int conversationId, int userId, List<Long> messageIds);

    List<ChatService.MessageSearchHit> searchMessages(int userId, String query, Integer conversationId);

    boolean renameGroup(int conversationId, int actorId, String newTitle);

    boolean addGroupMembers(int conversationId, int actorId, List<Integer> newUserIds,
                            java.util.Map<Integer, String> wrappedKeysForNewVersion);

    boolean setGroupMemberAdmin(int conversationId, int actorId, int targetUserId, boolean admin);

    boolean removeGroupMember(int conversationId, int actorId, int targetUserId,
                              java.util.Map<Integer, String> wrappedKeysForNewVersion);

    List<GroupMemberView> findGroupMembers(int conversationId);

    EncryptionInfo findEncryptionInfo(int conversationId);

    String findPublicKeyByUserId(int userId);

    String findWrappedGroupKey(int conversationId, int userId, int keyVersion);

    boolean insertEncryptedMessage(int conversationId, int senderId, String ciphertextBase64,
                                   int keyVersion, String nonceBase64);

    record EncryptionInfo(boolean encrypted, int currentKeyVersion) {
    }

    record GroupMemberView(int userId, String username, String fullName, String memberRole) {
    }
}