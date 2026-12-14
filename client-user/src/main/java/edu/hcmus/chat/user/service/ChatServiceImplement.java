package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.ui.DummyUserData.DummyContact;
import edu.hcmus.chat.user.ui.DummyUserData.DummyMessage;

import java.util.List;
import java.util.Objects;

public class ChatServiceImplement implements ChatService {

    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger(ChatServiceImplement.class.getName());

    private static final int MAX_GROUP_NAME_LENGTH = 100;
    private final ChatDao chatDao;
    private final EncryptedMessageSupport encryptionSupport;
    private final java.time.Clock clock;

    public ChatServiceImplement() {
        this(new ChatDaoImplement());
    }

    public ChatServiceImplement(ChatDao chatDao) {
        this(chatDao, java.time.Clock.systemUTC());
    }

    public ChatServiceImplement(ChatDao chatDao, java.time.Clock clock) {
        this.chatDao = Objects.requireNonNull(chatDao, "chatDao");
        this.encryptionSupport = new EncryptedMessageSupport(chatDao);
        this.clock = Objects.requireNonNull(clock, "clock");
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
        int currentUserId = requireCurrentUserId();
        var onlineSince = clock.instant().minus(edu.hcmus.chat.user.session.SessionPolicy.PRESENCE_WINDOW);
        var contacts = chatDao.findConversationsByUserId(currentUserId, onlineSince);
        return encryptionSupport.decryptContactPreviews(currentUserId, contacts);
    }

    @Override
    public List<DummyMessage> getMessages(int conversationId) {
        int currentUserId = requireCurrentUserId();
        var messages = chatDao.findMessagesByConversationId(conversationId, currentUserId);
        return encryptionSupport.decryptForDisplay(currentUserId, conversationId, messages);
    }

    @Override
    public void sendMessage(int conversationId, String content) {
        int currentUserId = requireCurrentUserId();
        if (content == null || content.trim().isEmpty()) {
            return;
        }
        String trimmed = content.trim();
        if (encryptionSupport.isEncrypted(conversationId)) {
            var outbound = encryptionSupport.prepareOutbound(currentUserId, conversationId, trimmed);
            if (outbound == null) {
                LOGGER.warning("Không mã hoá được tin nhắn cho hội thoại " + conversationId
                        + " (thiếu khoá nhóm), không gửi plaintext thay thế");
                return;
            }
            chatDao.insertEncryptedMessage(conversationId, currentUserId,
                    outbound.payload().ciphertextBase64(), outbound.keyVersion(), outbound.payload().nonceBase64());
            return;
        }
        chatDao.insertMessage(conversationId, currentUserId, trimmed);
    }

    @Override
    public boolean createGroup(String groupName, List<Integer> memberIds, boolean encryptedGroup) {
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

        java.util.LinkedHashSet<Integer> allMembers = new java.util.LinkedHashSet<>();
        allMembers.add(currentUserId);
        for (Integer id : memberIds) {
            if (id != null) {
                allMembers.add(id);
            }
        }
        if (!encryptedGroup) {
            // User explicitly chose a plain group: server-readable, AI usable.
            return chatDao.createGroupConversation(name, currentUserId, memberIds);
        }
        var wrappedKeys = encryptionSupport.planWrappedKeys(allMembers);
        if (wrappedKeys == null) {
            // Never downgrade a user-chosen E2EE group to plaintext: fail the
            // creation instead (the group is not created at all).
            LOGGER.warning("Không tạo được nhóm mã hoá vì có thành viên chưa có khoá công khai");
            return false;
        }
        return chatDao.createEncryptedGroupConversation(name, currentUserId, memberIds, wrappedKeys);
    }

    @Override
    public boolean clearHistory(int conversationId) {
        return chatDao.clearHistory(conversationId, requireCurrentUserId());
    }

    @Override
    public boolean deleteMessages(int conversationId, List<Long> messageIds) {
        return chatDao.deleteSelectedMessages(conversationId, requireCurrentUserId(), messageIds);
    }

    @Override
    public List<MessageSearchHit> searchMessages(String query, Integer conversationId) {
        if (query == null || query.trim().isEmpty()) {
            return List.of();
        }
        int currentUserId = requireCurrentUserId();
        var hits = chatDao.searchMessages(currentUserId, query, conversationId);
        return encryptionSupport.decryptHits(currentUserId, hits);
    }

    @Override
    public boolean renameGroup(int conversationId, String newName) {
        int currentUserId = requireCurrentUserId();
        if (newName == null || newName.trim().isEmpty() || newName.trim().length() > MAX_GROUP_NAME_LENGTH) {
            return false;
        }
        return chatDao.renameGroup(conversationId, currentUserId, newName.trim());
    }

    @Override
    public boolean addGroupMembers(int conversationId, List<Integer> newUserIds) {
        int currentUserId = requireCurrentUserId();
        if (newUserIds == null || newUserIds.isEmpty()) {
            return false;
        }
        java.util.Map<Integer, String> wrappedKeys = java.util.Map.of();
        if (encryptionSupport.isEncrypted(conversationId)) {
            var activeAfterAdd = new java.util.LinkedHashSet<>(chatDao.findMemberUserIds(conversationId));
            activeAfterAdd.addAll(newUserIds);
            activeAfterAdd.remove(currentUserId);
            activeAfterAdd.add(currentUserId);
            wrappedKeys = encryptionSupport.planWrappedKeys(activeAfterAdd);
            if (wrappedKeys == null) {
                LOGGER.warning("Không xoay được khoá nhóm khi thêm thành viên vì có thành viên chưa có public key");
                return false;
            }
        }
        return chatDao.addGroupMembers(conversationId, currentUserId, newUserIds, wrappedKeys);
    }

    @Override
    public boolean setGroupMemberAdmin(int conversationId, int targetUserId, boolean admin) {
        return chatDao.setGroupMemberAdmin(conversationId, requireCurrentUserId(), targetUserId, admin);
    }

    @Override
    public boolean removeGroupMember(int conversationId, int targetUserId) {
        int currentUserId = requireCurrentUserId();
        java.util.Map<Integer, String> wrappedKeys = java.util.Map.of();
        if (encryptionSupport.isEncrypted(conversationId)) {
            var remaining = new java.util.LinkedHashSet<>(chatDao.findMemberUserIds(conversationId));
            remaining.remove(targetUserId);
            wrappedKeys = encryptionSupport.planWrappedKeys(remaining);
            if (wrappedKeys == null) {
                LOGGER.warning("Không xoay được khoá nhóm khi xoá thành viên vì có thành viên chưa có public key");
                return false;
            }
        }
        return chatDao.removeGroupMember(conversationId, currentUserId, targetUserId, wrappedKeys);
    }

    @Override
    public List<GroupMemberInfo> getGroupMembers(int conversationId) {
        requireCurrentUserId();
        return chatDao.findGroupMembers(conversationId).stream()
                .map(view -> new GroupMemberInfo(view.userId(), view.username(), view.fullName(), view.memberRole()))
                .toList();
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
