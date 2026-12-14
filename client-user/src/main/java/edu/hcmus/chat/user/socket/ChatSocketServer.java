package edu.hcmus.chat.user.socket;

import edu.hcmus.chat.common.protocol.ApException;
import edu.hcmus.chat.common.protocol.server.ApDispatcher;
import edu.hcmus.chat.common.protocol.server.ApServer;
import edu.hcmus.chat.common.protocol.server.ApSession;
import edu.hcmus.chat.common.protocol.server.ApDispatcher;
import edu.hcmus.chat.common.protocol.server.ApServer;
import edu.hcmus.chat.common.protocol.server.ApSession;
import edu.hcmus.chat.common.model.AccountStatus;
import edu.hcmus.chat.common.model.User;
import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.dao.UserDao;
import edu.hcmus.chat.user.dao.UserDaoImplement;
import edu.hcmus.chat.user.service.ChatService;
import org.mindrot.jbcrypt.BCrypt;
import edu.hcmus.chat.user.ui.DummyUserData;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/**
 * Máy chủ chat trên nền AP-Protocol (devkit trong `common`, dùng nguyên
 * trạng không sửa): mỗi client kết nối một cổng TCP cho request/response
 * và một kênh event riêng để nhận tin nhắn tức thì từ máy chủ.
 *
 * <p>Xác thực gắn với kết nối: client gửi {@code /chat/login} với userId
 * của phiên đã đăng nhập ở tầng UI; các handler chỉ tin userId đã bind
 * trong {@link ApSession}, không tin trường userId do client tự khai báo
 * trong body của từng request.</p>
 */
public class ChatSocketServer implements AutoCloseable {

    public static final String EVENT_MESSAGE = "chat.message";

    public record LoginBody(int userId, String username, String password) {
    }

    public record UserBody(int userId) {
    }

    public record HistoryBody(int conversationId, int userId) {
    }

    public record SendBody(int conversationId, int senderId, String content, int keyVersion, String nonce) {
    }

    public record DirectBody(int userAId, int userBId) {
    }

    public record CreateGroupBody(String groupName, int creatorId, List<Integer> memberIds,
                                  java.util.Map<Integer, String> wrappedKeys) {
    }

    public record RenameGroupBody(int conversationId, int actorId, String newTitle) {
    }

    public record AddMembersBody(int conversationId, int actorId, List<Integer> newUserIds,
                                 java.util.Map<Integer, String> wrappedKeys) {
    }

    public record SetAdminBody(int conversationId, int actorId, int targetUserId, boolean admin) {
    }

    public record RemoveMemberBody(int conversationId, int actorId, int targetUserId,
                                   java.util.Map<Integer, String> wrappedKeys) {
    }

    public record MembersBody(int conversationId, int userId) {
    }

    public record MembersResponse(List<ChatDao.GroupMemberView> members) {
    }

    public record ClearHistoryBody(int conversationId, int userId) {
    }

    public record DeleteMessagesBody(int conversationId, int userId, List<Long> messageIds) {
    }

    public record SearchBody(String query, Integer conversationId, int userId) {
    }

    public record ConversationsResponse(List<DummyUserData.DummyContact> contacts) {
    }

    public record MessagesResponse(List<DummyUserData.DummyMessage> messages) {
    }

    public record ConversationIdResponse(int conversationId) {
    }

    public record SearchResponse(List<ChatService.MessageSearchHit> hits) {
    }

    public record MessageReceivedEvent(int conversationId, long messageId, int senderId) {
    }

    private final ChatDao chatDao;
    private final UserDao userDao;
    private final ApServer server;

    public ChatSocketServer(ChatDao chatDao) {
        this(chatDao, new UserDaoImplement(), 0);
    }

    public ChatSocketServer(ChatDao chatDao, int port) {
        this(chatDao, new UserDaoImplement(), port);
    }

    public ChatSocketServer(ChatDao chatDao, UserDao userDao, int port) {
        this.chatDao = Objects.requireNonNull(chatDao, "chatDao");
        this.userDao = Objects.requireNonNull(userDao, "userDao");
        ApDispatcher dispatcher = new ApDispatcher();
        dispatcher.send("/chat/login", LoginBody.class, (ctx, body) -> {
            // Xác minh phía server bằng chính DB: tra tài khoản theo username,
            // đối chiếu BCrypt và trạng thái ACTIVE. userId trong body chỉ là
            // lời khai của client để đối chiếu, identity bind vào kết nối là
            // userId của bản ghi đã xác minh chứ không phải giá trị tự khai.
            String username = body.username() == null ? "" : body.username().trim();
            User user = userDao.findByUsername(username)
                    .orElseThrow(() -> ApException.unauthorized("Thông tin đăng nhập không hợp lệ"));
            if (user.userId() != body.userId()
                    || user.accountStatus() != AccountStatus.ACTIVE
                    || body.password() == null
                    || !BCrypt.checkpw(body.password(), user.passwordHash())) {
                throw ApException.unauthorized("Thông tin đăng nhập không hợp lệ");
            }
            ctx.session().set("userId", user.userId());
            return null;
        });
        dispatcher.send("/chat/conversations", UserBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.userId());
            return new ConversationsResponse(chatDao.findConversationsByUserId(body.userId()));
        });
        dispatcher.send("/chat/history", HistoryBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.userId());
            return new MessagesResponse(chatDao.findMessagesByConversationId(body.conversationId(), body.userId()));
        });
        dispatcher.send("/chat/send", SendBody.class, (ctx, body) -> {
            int senderId = requireBoundUser(ctx, body.senderId());
            boolean inserted = body.keyVersion() > 0
                    ? chatDao.insertEncryptedMessage(body.conversationId(), senderId, body.content(),
                            body.keyVersion(), body.nonce())
                    : chatDao.insertMessage(body.conversationId(), senderId, body.content());
            if (inserted) {
                broadcastNewMessage(body.conversationId(), senderId);
            }
            return inserted;
        });
        dispatcher.send("/chat/direct", DirectBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.userAId());
            int conversationId = chatDao.createOrOpenDirectConversation(body.userAId(), body.userBId());
            return new ConversationIdResponse(conversationId);
        });
        dispatcher.send("/chat/createGroup", CreateGroupBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.creatorId());
            if (body.wrappedKeys() != null && !body.wrappedKeys().isEmpty()) {
                return chatDao.createEncryptedGroupConversation(
                        body.groupName(), body.creatorId(), body.memberIds(), body.wrappedKeys());
            }
            return chatDao.createGroupConversation(body.groupName(), body.creatorId(), body.memberIds());
        });
        dispatcher.send("/chat/renameGroup", RenameGroupBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.actorId());
            return chatDao.renameGroup(body.conversationId(), body.actorId(), body.newTitle());
        });
        dispatcher.send("/chat/addMembers", AddMembersBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.actorId());
            return chatDao.addGroupMembers(body.conversationId(), body.actorId(), body.newUserIds(),
                    body.wrappedKeys() == null ? java.util.Map.of() : body.wrappedKeys());
        });
        dispatcher.send("/chat/setAdmin", SetAdminBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.actorId());
            return chatDao.setGroupMemberAdmin(body.conversationId(), body.actorId(), body.targetUserId(), body.admin());
        });
        dispatcher.send("/chat/removeMember", RemoveMemberBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.actorId());
            return chatDao.removeGroupMember(body.conversationId(), body.actorId(), body.targetUserId(),
                    body.wrappedKeys() == null ? java.util.Map.of() : body.wrappedKeys());
        });
        dispatcher.send("/chat/members", MembersBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.userId());
            return new MembersResponse(chatDao.findGroupMembers(body.conversationId()));
        });
        dispatcher.send("/chat/clearHistory", ClearHistoryBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.userId());
            return chatDao.clearHistory(body.conversationId(), body.userId());
        });
        dispatcher.send("/chat/deleteMessages", DeleteMessagesBody.class, (ctx, body) -> {
            requireBoundUser(ctx, body.userId());
            return chatDao.deleteSelectedMessages(body.conversationId(), body.userId(), body.messageIds());
        });
        dispatcher.send("/chat/search", SearchBody.class, (ctx, body) -> {
            int boundUserId = requireBoundUser(ctx, body.userId());
            // Client gửi 0 cho "tìm trên tất cả hội thoại" (body JSON không có null cho số).
            Integer conversationId = body.conversationId() == null || body.conversationId() == 0
                    ? null : body.conversationId();
            return new SearchResponse(chatDao.searchMessages(boundUserId, body.query(), conversationId));
        });

        this.server = new ApServer(port, dispatcher)
                .canRegisterEvents(session -> session.get("userId") != null);
    }

    public void start() throws IOException {
        server.start();
    }

    public int port() {
        return server.port();
    }

    @Override
    public void close() {
        server.close();
    }

    private static int requireBoundUser(
            edu.hcmus.chat.common.protocol.server.ApContext ctx, int claimedUserId) throws ApException {
        Integer boundUserId = ctx.session().get("userId");
        if (boundUserId == null || boundUserId != claimedUserId) {
            throw ApException.unauthorized("Chưa đăng nhập qua socket hoặc lệch người dùng");
        }
        return boundUserId;
    }

    private void broadcastNewMessage(int conversationId, int senderId) {
        long messageId = latestMessageId(conversationId, senderId);
        var event = new MessageReceivedEvent(conversationId, messageId, senderId);
        List<Integer> memberIds = chatDao.findMemberUserIds(conversationId);
        for (ApSession session : server.sessions()) {
            Object bound = session.get("userId");
            if (!(bound instanceof Number number) || !memberIds.contains(number.intValue())) {
                continue;
            }
            if (session.eventSender() == null) {
                continue;
            }
            try {
                session.eventSender().send(EVENT_MESSAGE, event);
            } catch (IOException ignored) {
                // Client đích đã rời mạng; tin nhắn đã lưu DB và sẽ được thấy khi họ mở lại.
            }
        }
    }

    private long latestMessageId(int conversationId, int senderId) {
        var messages = chatDao.findMessagesByConversationId(conversationId, senderId);
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).senderId() == senderId) {
                return messages.get(i).messageId();
            }
        }
        return 0;
    }
}
