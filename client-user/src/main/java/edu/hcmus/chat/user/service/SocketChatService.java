package edu.hcmus.chat.user.service;

import edu.hcmus.chat.common.protocol.ApException;
import edu.hcmus.chat.common.protocol.client.ApClient;
import edu.hcmus.chat.common.protocol.event.ApEventListener;
import edu.hcmus.chat.common.protocol.event.ApEventListener;
import edu.hcmus.chat.user.dao.ChatDaoImplement;
import edu.hcmus.chat.user.session.SessionContext;
import edu.hcmus.chat.user.socket.ChatSocketServer;
import edu.hcmus.chat.user.ui.DummyUserData;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@link ChatService} over AP-Protocol: chat operations go over a TCP socket
 * to {@link ChatSocketServer}; new messages are pushed back over the event channel
 * as soon as the sender's send succeeds.
 *
 * <p>When the server is unreachable (not started), falls back to the direct
 * JDBC implementation so the UI keeps working locally; when
 * the server is present, everything goes over the socket. Identity always comes from
 * {@link SessionContext} and is bound to the connection via {@code /chat/login}.</p>
 */
public class SocketChatService implements ChatService {

    private static final Logger LOGGER = Logger.getLogger(SocketChatService.class.getName());
    private static final int DEFAULT_PORT = 19090;

    private final String host;
    private final int port;
    private final ChatService fallback;
    // Client-side only for key metadata/wrapped-key lookups; encrypted message
    // content still travels over the socket; the server never sees plaintext.
    private final EncryptedMessageSupport encryptionSupport = new EncryptedMessageSupport(new ChatDaoImplement());

    private ApClient client;
    private ApEventListener eventListener;
    private volatile int boundUserId = -1;
    private volatile Consumer<Integer> onMessageReceived = conversationId -> { };
    private final List<Consumer<DataChanged>> dataChangedListeners = new CopyOnWriteArrayList<>();

    /** Non-message change pushed by the server: reload the affected lists. */
    public record DataChanged(String scope, int conversationId) {
    }
    private volatile char[] connectionPassword;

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

    /**
     * Provides the current login's password to authenticate the socket connection
     * with the server (which verifies BCrypt server-side). Kept only in process
     * memory, cleared by {@link #clearConnectionPassword()}.
     * Without a password no socket connection is made (direct JDBC fallback).
     */
    public synchronized void setConnectionPassword(char[] password) {
        if (connectionPassword != null) {
            java.util.Arrays.fill(connectionPassword, '\0');
        }
        connectionPassword = password == null ? null : password.clone();
    }

    public synchronized void clearConnectionPassword() {
        if (connectionPassword != null) {
            java.util.Arrays.fill(connectionPassword, '\0');
            connectionPassword = null;
        }
        closeQuietlyLocked();
    }

    /** Registers the new-message callback (runs on the event thread; UI must hop to the EDT itself). */
    public void setOnMessageReceived(Consumer<Integer> listener) {
        this.onMessageReceived = listener == null ? conversationId -> { } : listener;
    }

    /** Subscribes to server-pushed data changes (friends, groups, presence). Runs on the event thread. */
    public void addDataChangedListener(Consumer<DataChanged> listener) {
        if (listener != null) {
            dataChangedListeners.add(listener);
        }
    }

    public void removeDataChangedListener(Consumer<DataChanged> listener) {
        dataChangedListeners.remove(listener);
    }

    /**
     * Relays a client-side mutation (e.g. a friend operation performed
     * directly against the DB) to the server so connected peers reload
     * their lists. Empty targets broadcast to everyone online; the event
     * carries no payload data. Best-effort: without a server this no-ops
     * and peers refresh on their next open, as before.
     */
    public void notifyDataChanged(String scope, int conversationId, Collection<Integer> targetUserIds) {
        int userId;
        try {
            userId = requireCurrentUserId();
        } catch (IllegalStateException e) {
            return;
        }
        if (!ensureConnected(userId)) {
            return;
        }
        try {
            client.send("/chat/notifyChanged", Map.of(
                    "actorId", userId,
                    "scope", scope,
                    "conversationId", conversationId,
                    "targetUserIds", targetUserIds == null ? List.of() : List.copyOf(targetUserIds)),
                    Void.class);
        } catch (Exception e) {
            logSocketFailure("gửi thông báo làm mới dữ liệu", e);
            closeQuietlyLocked();
        }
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
        if (connectionPassword == null || connectionPassword.length == 0) {
            return false;
        }
        closeQuietlyLocked();
        try {
            client = ApClient.connect(host, port);
            client.send("/chat/login", Map.of(
                    "userId", currentUserId,
                    "username", SessionContext.currentUsername(),
                    "password", new String(connectionPassword)), Void.class);
            boundUserId = currentUserId;
            eventListener = new ApEventListener();
            eventListener.on(ChatSocketServer.EVENT_MESSAGE, ChatSocketServer.MessageReceivedEvent.class,
                    event -> onMessageReceived.accept(event.conversationId()));
            eventListener.on(ChatSocketServer.EVENT_CHANGED, ChatSocketServer.DataChangedEvent.class,
                    event -> {
                        DataChanged changed = new DataChanged(event.scope(), event.conversationId());
                        for (Consumer<DataChanged> listener : dataChangedListeners) {
                            try {
                                listener.accept(changed);
                            } catch (RuntimeException ignored) {
                                // One broken listener must not stop the others.
                            }
                        }
                    });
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
                // closing the event channel; errors ignored on client close
            }
            eventListener = null;
        }
        if (client != null) {
            try {
                client.close();
            } catch (Exception ignored) {
                // closing the connection; errors ignored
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
                return response == null || response.contacts() == null ? fallback.getConversations()
                        : encryptionSupport.decryptContactPreviews(userId, response.contacts());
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
                return response == null || response.messages() == null ? fallback.getMessages(conversationId)
                        : encryptionSupport.decryptForDisplay(userId, conversationId, response.messages());
            } catch (Exception e) {
                logSocketFailure("tải lịch sử hội thoại", e);
                closeQuietlyLocked();
            }
        }
        return fallback.getMessages(conversationId);
    }

    @Override
    public boolean sendMessage(int conversationId, String content) {
        int userId = requireCurrentUserId();
        if (content == null || content.trim().isEmpty()) {
            return false;
        }
        if (ensureConnected(userId)) {
            try {
                if (encryptionSupport.isEncrypted(conversationId)) {
                    var outbound = encryptionSupport.prepareOutbound(userId, conversationId, content.trim());
                    if (outbound == null) {
                        LOGGER.warning("Không mã hoá được tin nhắn cho hội thoại " + conversationId
                                + " (thiếu khoá nhóm), không gửi plaintext thay thế");
                        return false;
                    }
                    return Boolean.TRUE.equals(client.send("/chat/send",
                            Map.of("conversationId", conversationId, "senderId", userId,
                                    "content", outbound.payload().ciphertextBase64(),
                                    "keyVersion", outbound.keyVersion(),
                                    "nonce", outbound.payload().nonceBase64()),
                            Boolean.class));
                }
                return Boolean.TRUE.equals(client.send("/chat/send",
                        Map.of("conversationId", conversationId, "senderId", userId, "content", content.trim()),
                        Boolean.class));
            } catch (Exception e) {
                // The server may have committed before the ack was lost; falling
                // back to JDBC here would duplicate the message. Report failure
                // instead and let the user retry consciously.
                logSocketFailure("gửi tin nhắn qua socket", e);
                closeQuietlyLocked();
                return false;
            }
        }
        return fallback.sendMessage(conversationId, content);
    }

    @Override
    public boolean createGroup(String groupName, List<Integer> memberIds, boolean encryptedGroup) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                java.util.LinkedHashSet<Integer> allMembers = new java.util.LinkedHashSet<>();
                allMembers.add(userId);
                if (memberIds != null) {
                    for (Integer id : memberIds) {
                        if (id != null) {
                            allMembers.add(id);
                        }
                    }
                }
                Map<String, Object> body = new java.util.HashMap<>();
                body.put("groupName", groupName);
                body.put("creatorId", userId);
                body.put("memberIds", memberIds);
                body.put("encrypted", encryptedGroup);
                if (encryptedGroup) {
                    var wrappedKeys = encryptionSupport.planWrappedKeys(allMembers);
                    if (wrappedKeys == null) {
                        // Never downgrade a user-chosen E2EE group to plaintext.
                        LOGGER.warning("Không tạo được nhóm mã hoá qua socket vì có thành viên chưa có khoá công khai");
                        return false;
                    }
                    body.put("wrappedKeys", wrappedKeys);
                }
                Boolean created = client.send("/chat/createGroup", body, Boolean.class);
                return Boolean.TRUE.equals(created);
            } catch (Exception e) {
                logSocketFailure("tạo nhóm qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.createGroup(groupName, memberIds, encryptedGroup);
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
        int createdId = fallback.createOrOpenDirectConversation(otherUserId);
        if (createdId > 0) {
            notifyDataChanged("conversation", createdId, List.of(otherUserId));
        }
        return createdId;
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
        boolean cleared = fallback.clearHistory(conversationId);
        if (cleared) {
            notifyDataChanged("conversation", conversationId, List.of(userId));
        }
        return cleared;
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
        boolean deleted = fallback.deleteMessages(conversationId, messageIds);
        if (deleted) {
            notifyDataChanged("conversation", conversationId, List.of(userId));
        }
        return deleted;
    }

    @Override
    public List<MessageSearchHit> searchMessages(String query, Integer conversationId) {
        int userId = requireCurrentUserId();
        if (query == null || query.trim().isEmpty()) {
            return List.of();
        }
        if (conversationId == null || encryptionSupport.isEncrypted(conversationId)) {
            // Global search spans encrypted groups whose ciphertext the DAO
            // SQL cannot match; the JDBC fallback decrypts before filtering.
            return fallback.searchMessages(query, conversationId);
        }
        if (ensureConnected(userId)) {
            try {
                var response = client.send("/chat/search",
                        Map.of("query", query, "conversationId", conversationId == null ? 0 : conversationId,
                                "userId", userId),
                        ChatSocketServer.SearchResponse.class);
                if (response != null && response.hits() != null) {
                    // The server interprets conversationId = 0 as a global search.
                    return encryptionSupport.decryptHits(userId, response.hits());
                }
            } catch (Exception e) {
                logSocketFailure("tìm kiếm tin nhắn qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.searchMessages(query, conversationId);
    }

    public record MembersResponse(List<GroupMemberInfo> members) {
    }

    @Override
    public boolean renameGroup(int conversationId, String newName) {
        int userId = requireCurrentUserId();
        if (newName == null || newName.trim().isEmpty() || newName.trim().length() > 100) {
            return false;
        }
        if (ensureConnected(userId)) {
            try {
                Boolean renamed = client.send("/chat/renameGroup",
                        Map.of("conversationId", conversationId, "actorId", userId, "newTitle", newName.trim()),
                        Boolean.class);
                return Boolean.TRUE.equals(renamed);
            } catch (Exception e) {
                logSocketFailure("đổi tên nhóm qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.renameGroup(conversationId, newName);
    }

    @Override
    public boolean addGroupMembers(int conversationId, List<Integer> newUserIds) {
        int userId = requireCurrentUserId();
        if (newUserIds == null || newUserIds.isEmpty()) {
            return false;
        }
        Map<Integer, String> wrappedKeys = rotationPlanForAdd(conversationId, newUserIds);
        if (wrappedKeys == null) {
            return false;
        }
        if (ensureConnected(userId)) {
            try {
                Boolean added = client.send("/chat/addMembers",
                        Map.of("conversationId", conversationId, "actorId", userId,
                                "newUserIds", newUserIds, "wrappedKeys", wrappedKeys),
                        Boolean.class);
                return Boolean.TRUE.equals(added);
            } catch (Exception e) {
                logSocketFailure("thêm thành viên qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.addGroupMembers(conversationId, newUserIds);
    }

    @Override
    public boolean setGroupMemberAdmin(int conversationId, int targetUserId, boolean admin) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                Boolean updated = client.send("/chat/setAdmin",
                        Map.of("conversationId", conversationId, "actorId", userId,
                                "targetUserId", targetUserId, "admin", admin),
                        Boolean.class);
                return Boolean.TRUE.equals(updated);
            } catch (Exception e) {
                logSocketFailure("gán quyền admin qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.setGroupMemberAdmin(conversationId, targetUserId, admin);
    }

    @Override
    public boolean removeGroupMember(int conversationId, int targetUserId) {
        int userId = requireCurrentUserId();
        Map<Integer, String> wrappedKeys = rotationPlanForRemove(conversationId, targetUserId);
        if (wrappedKeys == null) {
            return false;
        }
        if (ensureConnected(userId)) {
            try {
                Boolean removed = client.send("/chat/removeMember",
                        Map.of("conversationId", conversationId, "actorId", userId,
                                "targetUserId", targetUserId, "wrappedKeys", wrappedKeys),
                        Boolean.class);
                return Boolean.TRUE.equals(removed);
            } catch (Exception e) {
                logSocketFailure("xoá thành viên qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.removeGroupMember(conversationId, targetUserId);
    }

    @Override
    public List<GroupMemberInfo> getGroupMembers(int conversationId) {
        int userId = requireCurrentUserId();
        if (ensureConnected(userId)) {
            try {
                var response = client.send("/chat/members",
                        Map.of("conversationId", conversationId, "userId", userId),
                        MembersResponse.class);
                if (response != null && response.members() != null) {
                    return response.members();
                }
            } catch (Exception e) {
                logSocketFailure("tải thành viên nhóm qua socket", e);
                closeQuietlyLocked();
            }
        }
        return fallback.getGroupMembers(conversationId);
    }

    private Map<Integer, String> rotationPlanForAdd(int conversationId, List<Integer> newUserIds) {
        if (!encryptionSupport.isEncrypted(conversationId)) {
            return Map.of();
        }
        var activeAfter = new java.util.LinkedHashSet<>(
                fallback.getGroupMembers(conversationId).stream().map(GroupMemberInfo::userId).toList());
        activeAfter.addAll(newUserIds);
        activeAfter.add(requireCurrentUserId());
        return encryptionSupport.planWrappedKeysForActiveAfter(conversationId, activeAfter);
    }

    private Map<Integer, String> rotationPlanForRemove(int conversationId, int targetUserId) {
        if (!encryptionSupport.isEncrypted(conversationId)) {
            return Map.of();
        }
        var remaining = new java.util.LinkedHashSet<>(
                fallback.getGroupMembers(conversationId).stream().map(GroupMemberInfo::userId).toList());
        remaining.remove(targetUserId);
        return encryptionSupport.planWrappedKeysForActiveAfter(conversationId, remaining);
    }

    private void logSocketFailure(String action, Exception e) {
        LOGGER.log(Level.WARNING, "Lỗi khi " + action + " qua socket, chuyển sang bản JDBC trực tiếp", e);
    }
}
