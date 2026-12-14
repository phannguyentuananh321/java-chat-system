package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.service.ChatService;
import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.util.List;

public interface ChatDao {
    List<DummyContact> findConversationsByUserId(int userId);
    List<DummyMessage> findMessagesByConversationId(int conversationId, int userId);
    boolean insertMessage(int conversationId, int senderId, String content);
    boolean createGroupConversation(String groupName, int creatorId, List<Integer> memberIds);

    /**
     * Mở hội thoại 1-1 sẵn có giữa hai người hoặc tạo mới nếu chưa có.
     *
     * @return conversation_id của hội thoại, hoặc 0 nếu một trong hai tài
     *         khoản không tồn tại/đã bị xoá hoặc hai người trùng nhau
     */
    int createOrOpenDirectConversation(int userAId, int userBId);

    List<Integer> findMemberUserIds(int conversationId);

    boolean clearHistory(int conversationId, int userId);

    boolean deleteSelectedMessages(int conversationId, int userId, List<Long> messageIds);

    List<ChatService.MessageSearchHit> searchMessages(int userId, String query, Integer conversationId);
}