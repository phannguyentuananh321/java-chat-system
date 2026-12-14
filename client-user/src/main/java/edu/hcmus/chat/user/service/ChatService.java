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
}
