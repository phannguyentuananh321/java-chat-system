package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.protocol.ApException;
import edu.hcmus.chat.common.protocol.client.ApClient;
import edu.hcmus.chat.common.protocol.event.ApEventListener;
import edu.hcmus.chat.common.protocol.event.ApEventListener;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.socket.ChatSocketServer;
import edu.hcmus.chat.user.ui.DummyUserData;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@link ChatService} chạy qua AP-Protocol: thao tác chat đi qua TCP socket
 * tới {@link ChatSocketServer}, tin nhắn mới được máy chủ đẩy về qua kênh
 * event ngay khi người gửi gửi thành công.
 *
 * <p>Khi máy chủ không kết nối được (chưa khởi động), service rơi về bản
 * JDBC trực tiếp hiện có để giao diện vẫn dùng được ở chế độ cục bộ; khi
 * máy chủ có mặt, mọi thao tác đều đi qua socket. Identity luôn lấy từ
 * {@link SessionContext} và được bind với kết nối bằng {@code /chat/login}.</p>
 */
public class SocketChatService implements ChatService {

    private static final Logger LOGGER = Logger.getLogger(SocketChatService.class.getName());
    private static final int DEFAULT_PORT = 19090;

    private final String host;
    private final int port;
    private final ChatService fallback;

    private ApClient client;
    private ApEventListener eventListener;
    private volatile int boundUserId = -1;
    private volatile Consumer<Integer> onMessageReceived = conversationId -> { };

    public SocketChatService() {
        this(resolveHost(), resolvePort(), new ChatServiceImplement());
    }

    SocketChatService(String host, int port, ChatService fallback) {
        this.host = Objects.requireNonNull(host, "host");
        this.port = port;
        this.fallback = Objects.requireNonNull(fallback, "fallback");
    }

    private static String resolveHost() {
        String host = System.getenv("CHAT_SERVER_HOST");
        return host == null || host.isBlank() ? "127.0.0.1" : host.trim();
    }

    private static int resolvePort() {
        String raw = System.getenv("CHAT_SERVER_PORT");
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PORT;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return DEFAULT_PORT;
        }
    }

    /** Đăng ký nhận thông báo có tin nhắn mới (chạy trên luồng event, UI phải tự chuyển sang EDT). */
    public void setOnMessageReceived(Consumer<Integer> listener) {
        this.onMessageReceived = listener == null ? conversationId -> { } : listener;
    }

    public synchronized boolean isConnected() {
        return client != null && !client.isClosed();
    }

    public synchronized void close() {
        closeQuietlyLocked();
    }

    private int requireCurrentUserId() {
        Integer currentUserId = SessionContext.currentUserId();
        if (!SessionContext.isOperational() || currentUserId == null) {
            throw new IllegalStateException("Phiên đăng nhập chưa được xác minh");
        }
        return currentUserId;
    }

    private synchronized boolean ensureConnected(int currentUserId) {
        if (client != null && !client.isClosed() && boundUserId == currentUserId) {
            return true;
        }
        closeQuietlyLocked();
        try {
            client = ApClient.connect(host, port);
            client.send("/chat/login", Map.of("userId", currentUserId), Void.class);
            boundUserId = currentUserId;
            eventListener = new ApEventListener();
            eventListener.on(ChatSocketServer.EVENT_MESSAGE, ChatSocketServer.MessageReceivedEvent.class,
                    event -> onMessageReceived.accept(event.conversationId()));
            eventListener.onConnectionLost(() -> {
                synchronized (SocketChatService.this) {
                    boundUserId = -1;
                }
            });
            client.registerEvents(eventListener);
            return true;
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Không kết nối được máy chủ chat tại " + host + ":" + port
                    + "; dùng bản JDBC trực tiếp", e);
            closeQuietlyLocked();
            return false;
        }
    }

    private void closeQuietlyLocked() {
        boundUserId = -1;
        if (eventListener != null) {
            try {
                eventListener.close();
            } catch (Exception ignored) {
                // đóng kênh event, lỗi bỏ qua khi đóng client
            }
            eventListener = null;
        }
        if (client != null) {
            try {
                client.close();
            } catch (Exception ignored) {
                // đóng kết nối, lỗi bỏ qua
            }
            client = null;
        }
    }

    @Override
    public List<DummyUserData.DummyContact> getConversations() {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                var response = client.send("/chat/conversations", Map.of("userId", userId),
                        ChatSocketServer.ConversationsResponse.class);
                return response == null || response.contacts() == null ? fallback.getConversations() : response.contacts();
            } catch (Exception e) {
                logSocketFailure("tải danh sách hội thoại", e);
                closeQuietlyLocked();
            }
        }
        return fallback.getConversations();
    }

    @Override
    public List<DummyUserData.DummyMessage> getMessages(int conversationId) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                var response = client.send("/chat/history",
                        Map.of("conversationId", conversationId, "userId", userId),
                        ChatSocketServer.MessagesResponse.class);
                return response == null || response.messages() == null ? fallback.getMessages(conversationId) : response.messages();
            } catch (Exception e) {
                logSocketFailure("tải lịch sử hội thoại", e);
                closeQuietlyLocked();
            }
        }
        return fallback.getMessages(conversationId);
    }

    @Override
    public void sendMessage(int conversationId, String content) {
        int userId = requireCurrentUserId();
        if (content == null || content.trim().isEmpty()) {
            return;
        }
        if (ensureConnected(userId)) {
            try {
                client.send("/chat/send",
                        Map.of("conversationId", conversationId, "senderId", userId, "content", content.trim()),
                        Boolean.class);
                return;
            } catch (Exception e) {
                logSocketFailure("gửi tin nhắn qua socket", e);
                closeQuietlyLocked();
            }
        }
        fallback.sendMessage(conversationId, content);
    }

    @Override
    public boolean createGroup(String groupName, List<Integer> memberIds) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                Boolean created = client.send("/chat/createGroup",
                        Map.of("groupName", groupName, "creatorId", userId, "memberIds", memberIds),
                        Boolean.class);
                return Boolean.TRUE.equals(created);
            } catch (Exception e) {
                logSocketFailure("tạo nhóm qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.createGroup(groupName, memberIds);
    }

    @Override
    public int createOrOpenDirectConversation(int otherUserId) {
        int userId = requireCurrentUserId();
        if (otherUserId == userId) {
            return 0;
        }
        if (ensureConnected(userId)) {
            try {
                var response = client.send("/chat/direct",
                        Map.of("userAId", userId, "userBId", otherUserId),
                        ChatSocketServer.ConversationIdResponse.class);
                return response == null ? fallback.createOrOpenDirectConversation(otherUserId)
                        : response.conversationId();
            } catch (Exception e) {
                logSocketFailure("mở hội thoại trực tiếp qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.createOrOpenDirectConversation(otherUserId);
    }

    @Override
    public boolean clearHistory(int conversationId) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                Boolean cleared = client.send("/chat/clearHistory",
                        Map.of("conversationId", conversationId, "userId", userId), Boolean.class);
                return Boolean.TRUE.equals(cleared);
            } catch (Exception e) {
                logSocketFailure("xoá lịch sử qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.clearHistory(conversationId);
    }

    @Override
    public boolean deleteMessages(int conversationId, List<Long> messageIds) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                Boolean deleted = client.send("/chat/deleteMessages",
                        Map.of("conversationId", conversationId, "userId", userId, "messageIds", messageIds),
                        Boolean.class);
                return Boolean.TRUE.equals(deleted);
            } catch (Exception e) {
                logSocketFailure("xoá tin nhắn qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.deleteMessages(conversationId, messageIds);
    }

    @Override
    public List<MessageSearchHit> searchMessages(String query, Integer conversationId) {
        int userId = requireCurrentUserId();
        if (query == null || query.trim().isEmpty()) {
            return List.of();
        }
        if (ensureConnected(userId)) {
            try {
                var response = client.send("/chat/search",
                        Map.of("query", query, "conversationId", conversationId == null ? 0 : conversationId,
                                "userId", userId),
                        ChatSocketServer.SearchResponse.class);
                if (response != null && response.hits() != null) {
                    // Máy chủ diễn giải conversationId = 0 là tìm toàn cục.
                    return response.hits();
                }
            } catch (Exception e) {
                logSocketFailure("tìm kiếm tin nhắn qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.searchMessages(query, conversationId);
    }

    private void logSocketFailure(String action, Exception e) {
        LOGGER.log(Level.WARNING, "Lỗi khi " + action + " qua socket, chuyển sang bản JDBC trực tiếp", e);
    }
}
