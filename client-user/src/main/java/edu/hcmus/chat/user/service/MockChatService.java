package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.ui.DummyUserData;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Sample-data ChatService implementation for Version 1.
 * Supports per-conversation message separation (conversationId)
 * and stores newly sent messages in working-session memory.
 */
public class MockChatService implements ChatService {

    @Override
    public List<DummyUserData.DummyContact> getConversations() {
        return new ArrayList<>(DummyUserData.getDummyContacts());
    }

    @Override
    public List<DummyUserData.DummyMessage> getMessages(int conversationId) {
        return new ArrayList<>(DummyUserData.getDummyMessages(conversationId));
    }

    @Override
    public boolean sendMessage(int conversationId, String content) {
        String currentTime = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        DummyUserData.DummyMessage newMsg = new DummyUserData.DummyMessage(
                System.currentTimeMillis(),
                1,
                "Tôi",
                content,
                currentTime,
                true
        );
        DummyUserData.addMessage(conversationId, newMsg);
        return true;
    }

    @Override
    public boolean createGroup(String groupName, List<Integer> memberIds, boolean encryptedGroup) {
        return groupName != null && !groupName.trim().isEmpty();
    }

    @Override
    public int createOrOpenDirectConversation(int otherUserId) {
        return 1;
    }

    @Override
    public boolean clearHistory(int conversationId) {
        return true;
    }

    @Override
    public boolean deleteMessages(int conversationId, List<Long> messageIds) {
        return true;
    }

    @Override
    public List<MessageSearchHit> searchMessages(String query, Integer conversationId) {
        return List.of();
    }

    @Override
    public boolean renameGroup(int conversationId, String newName) {
        return true;
    }

    @Override
    public boolean addGroupMembers(int conversationId, List<Integer> newUserIds) {
        return true;
    }

    @Override
    public boolean setGroupMemberAdmin(int conversationId, int targetUserId, boolean admin) {
        return true;
    }

    @Override
    public boolean removeGroupMember(int conversationId, int targetUserId) {
        return true;
    }

    @Override
    public List<GroupMemberInfo> getGroupMembers(int conversationId) {
        return List.of();
    }
}
