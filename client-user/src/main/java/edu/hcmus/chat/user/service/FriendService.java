package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.ui.DummyUserData;

import java.util.List;

/**
 * Hợp đồng dịch vụ quản lý bạn bè và kết bạn cho Phân hệ Người dùng.
 *
 * <p>Mọi thao tác đều dựa trên người dùng của phiên đăng nhập hiện tại
 * ({@code SessionContext}); khi phiên chưa được xác minh, các phương thức
 * ném {@link IllegalStateException} thay vì âm thầm trả rỗng/false để giao
 * diện không hiểu nhầm là không có dữ liệu/thất bại nghiệp vụ.</p>
 */
public interface FriendService {

    List<DummyUserData.DummyFriend> getFriends();

    List<DummyUserData.DummyFriend> getFriends(String nameFilter);

    List<DummyUserData.DummyFriend> getOnlineFriends(String nameFilter);

    List<DummyUserData.DummyFriend> searchUsers(String query);

    List<DummyUserData.DummyFriendRequest> getFriendRequests();

    List<DummyUserData.DummyFriendRequest> getFriendRequests(String nameFilter);

    boolean sendFriendRequest(String targetUsername);

    boolean acceptFriendRequest(int requestId);

    boolean rejectFriendRequest(int requestId);

    boolean removeFriend(int friendId);

    boolean blockUser(int targetUserId);

    boolean reportSpam(int reportedUserId);
}
