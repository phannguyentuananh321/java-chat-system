package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.util.List;

public class ChatServiceImplement implements ChatService {
    private static final int MAX_GROUP_NAME_LENGTH = 100;
    private final ChatDao chatDao = new ChatDaoImplement();
    private final int currentUserId = 2;// TODO: thay bằng SessionContext

    @Override
    public List<DummyContact> getConversations() {
        return chatDao.findConversationsByUserId(currentUserId);
    }

    @Override
    public List<DummyMessage> getMessages(int conversationId) {
        return chatDao.findMessagesByConversationId(conversationId, currentUserId);
    }

    @Override
    public void sendMessage(int conversationId, String content) {
        if (content == null || content.trim().isEmpty()) {
            return;
        }
        chatDao.insertMessage(conversationId, currentUserId, content.trim());
    }

    @Override
    public boolean createGroup(String groupName, List<Integer> memberIds) {
        if (groupName == null) {
            return false;
        }

        String name = groupName.trim();
        if (name.isEmpty() || name.length() > MAX_GROUP_NAME_LENGTH) {
            return false;
        }
        if (memberIds == null || memberIds.isEmpty()) {
            return false;
        }

        boolean hasOtherMember = memberIds.stream().anyMatch(id -> id != null && id != currentUserId);
        if (!hasOtherMember) {
            return false;
        }

        return chatDao.createGroupConversation(name, currentUserId, memberIds);
    }
}