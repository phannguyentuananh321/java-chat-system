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
 * Chat server on AP-Protocol (the `common` devkit, used as-is
 * without modification): each client holds one TCP port for request/response
 * and a separate event channel for instant server pushes.
 *
 * <p>Connection-bound authentication: the client sends {@code /chat/login} with the userId
 * of its UI login session; handlers only trust the userId bound
 * in {@link ApSession}, never a client-claimed userId field
 * in each request body.</p>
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
                                  java.util.Map<Integer, String> wrappedKeys, boolean encrypted) {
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
            // Verify server-side against the DB itself: look up by username,
            // compare BCrypt and ACTIVE status. The body userId is only a claim to cross-check;
            // the connection binds to the verified record's userId, not to the claimed value.
            // (continued: identity bound to the connection is the verified record's userId.)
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
            return new ConversationsResponse(chatDao.findConversationsByUserId(body.userId(),
                    java.time.Instant.now().minus(edu.hcmus.chat.user.session.SessionPolicy.PRESENCE_WINDOW)));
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
            if (body.encrypted()) {
                // Server-side mirror of the client rule: an E2EE group is
                // created only with wrapped keys for its members, and is
                // never silently downgraded to a plain group.
                if (body.wrappedKeys() == null || body.wrappedKeys().isEmpty()) {
                    return false;
                }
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
            // Client sends 0 for "search all conversations" (JSON numeric bodies have no null).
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
                // Destination client left the network; the message is saved in DB and seen on return.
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
