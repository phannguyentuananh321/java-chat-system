package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.ui.DummyUserData;

import java.util.List;

/**
 * Hợp đồng dịch vụ hội thoại và tin nhắn cho Phân hệ Người dùng.
 */
public interface ChatService {

    List<DummyUserData.DummyContact> getConversations();

    List<DummyUserData.DummyMessage> getMessages(int conversationId);

    void sendMessage(int conversationId, String content);

    boolean createGroup(String groupName, List<Integer> memberIds);

    /**
     * Mở (hoặc tạo mới nếu chưa có) hội thoại 1-1 với người còn lại.
     *
     * @return conversation_id, hoặc 0 nếu người còn lại không tồn tại/đã bị
     *         xoá hoặc trùng với tài khoản hiện tại
     * @throws IllegalStateException nếu phiên đăng nhập chưa được xác minh
     */
    int createOrOpenDirectConversation(int otherUserId);

    /** Xoá toàn bộ lịch sử hiển thị của hội thoại đối với người dùng hiện tại. */
    boolean clearHistory(int conversationId);

    /** Xoá các tin nhắn được chọn khỏi tầm nhìn của người dùng hiện tại. */
    boolean deleteMessages(int conversationId, List<Long> messageIds);

    /**
     * Tìm chuỗi trong các tin nhắn người dùng hiện tại nhìn thấy được.
     *
     * @param conversationId null để tìm trên tất cả hội thoại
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
