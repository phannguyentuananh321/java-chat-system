package edu.hcmus.chat.user.dao;

import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.util.List;

public interface ChatDao {
    List<DummyContact> findConversationsByUserId(int userId);
    List<DummyMessage> findMessagesByConversationId(int conversationId, int userId);
    boolean insertMessage(int conversationId, int senderId, String content);
    boolean createGroupConversation(String groupName, int creatorId, List<Integer> memberIds);
}