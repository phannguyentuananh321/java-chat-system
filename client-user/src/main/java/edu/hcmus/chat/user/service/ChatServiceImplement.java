package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.util.List;
import java.util.Objects;

public class ChatServiceImplement implements ChatService {
    private static final int MAX_GROUP_NAME_LENGTH = 100;
    private final ChatDao chatDao;

    public ChatServiceImplement() {
        this(new ChatDaoImplement());
    }

    ChatServiceImplement(ChatDao chatDao) {
        this.chatDao = Objects.requireNonNull(chatDao, "chatDao");
    }

    private int requireCurrentUserId() {
        Integer currentUserId = SessionContext.currentUserId();
        if (!SessionContext.isOperational() || currentUserId == null) {
            throw new IllegalStateException("Phiên đăng nhập chưa được xác minh");
        }
        return currentUserId;
    }

    @Override
    public List<DummyContact> getConversations() {
        return chatDao.findConversationsByUserId(requireCurrentUserId());
    }

    @Override
    public List<DummyMessage> getMessages(int conversationId) {
        return chatDao.findMessagesByConversationId(conversationId, requireCurrentUserId());
    }

    @Override
    public void sendMessage(int conversationId, String content) {
        int currentUserId = requireCurrentUserId();
        if (content == null || content.trim().isEmpty()) {
            return;
        }
        chatDao.insertMessage(conversationId, currentUserId, content.trim());
    }

    @Override
    public boolean createGroup(String groupName, List<Integer> memberIds) {
        int currentUserId = requireCurrentUserId();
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

    @Override
    public int createOrOpenDirectConversation(int otherUserId) {
        int currentUserId = requireCurrentUserId();
        if (otherUserId == currentUserId) {
            return 0;
        }
        return chatDao.createOrOpenDirectConversation(currentUserId, otherUserId);
    }
}
