package edu.hcmus.chat.user.service;

import edu.hcmus.chat.user.dao.ChatDao;
import edu.hcmus.chat.user.security.GroupCrypto;
import edu.hcmus.chat.user.security.UserKeyHolder;
import edu.hcmus.chat.user.ui.DummyUserData;

import javax.crypto.SecretKey;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Client-side encrypt/decrypt for encrypted groups. The server (and DB) only
 * sees ciphertext plus group keys wrapped with each member's public key;
 * plaintext and the plain group key exist only in the current user's memory
 * (see {@link UserKeyHolder}).
 */
class EncryptedMessageSupport {

    private static final Logger LOGGER = Logger.getLogger(EncryptedMessageSupport.class.getName());
    static final String UNREADABLE_PLACEHOLDER = "[Tin nhắn đã mã hoá]";

    private final ChatDao chatDao;

    EncryptedMessageSupport(ChatDao chatDao) {
        this.chatDao = Objects.requireNonNull(chatDao, "chatDao");
    }

    /**
     * Generates a new group key and wraps it for every listed member.
     *
     * @return map of userId -> wrapped key, or null if any member
     *         has no public key yet (no safe group creation/rotation then)
     */
    Map<Integer, String> planWrappedKeys(Collection<Integer> memberUserIds) {
        try {
            SecretKey groupKey = GroupCrypto.generateGroupKey();
            Map<Integer, String> wrapped = new LinkedHashMap<>();
            for (Integer userId : memberUserIds) {
                String publicKeyBase64 = chatDao.findPublicKeyByUserId(userId);
                if (publicKeyBase64 == null || publicKeyBase64.isBlank()) {
                    return null;
                }
                PublicKey publicKey = GroupCrypto.decodePublicKey(publicKeyBase64);
                wrapped.put(userId, GroupCrypto.wrapGroupKey(groupKey, publicKey));
            }
            return wrapped;
        } catch (GeneralSecurityException e) {
            LOGGER.log(Level.WARNING, "Không bọc được khoá nhóm cho thành viên", e);
            return null;
        }
    }

    Map<Integer, String> wrapExistingKey(SecretKey groupKey, Collection<Integer> memberUserIds) {
        try {
            Map<Integer, String> wrapped = new LinkedHashMap<>();
            for (Integer userId : memberUserIds) {
                String publicKeyBase64 = chatDao.findPublicKeyByUserId(userId);
                if (publicKeyBase64 == null || publicKeyBase64.isBlank()) {
                    return null;
                }
                wrapped.put(userId, GroupCrypto.wrapGroupKey(groupKey, GroupCrypto.decodePublicKey(publicKeyBase64)));
            }
            return wrapped;
        } catch (GeneralSecurityException e) {
            LOGGER.log(Level.WARNING, "Không bọc được khoá nhóm cho thành viên", e);
            return null;
        }
    }

    SecretKey resolveGroupKey(int userId, int conversationId, int keyVersion) {
        SecretKey cached = UserKeyHolder.getGroupKey(userId, conversationId, keyVersion);
        if (cached != null) {
            return cached;
        }
        PrivateKey privateKey = UserKeyHolder.getPrivateKey(userId);
        String wrapped = chatDao.findWrappedGroupKey(conversationId, userId, keyVersion);
        if (privateKey == null || wrapped == null) {
            return null;
        }
        try {
            SecretKey groupKey = GroupCrypto.unwrapGroupKey(wrapped, privateKey);
            UserKeyHolder.putGroupKey(userId, conversationId, keyVersion, groupKey);
            return groupKey;
        } catch (GeneralSecurityException e) {
            LOGGER.log(Level.WARNING, "Không giải bọc được khoá nhóm " + conversationId, e);
            return null;
        }
    }

    GroupCrypto.EncryptedPayload encryptForSend(int userId, int conversationId, String plaintext) {
        ChatDao.EncryptionInfo info = chatDao.findEncryptionInfo(conversationId);
        if (!info.encrypted()) {
            return null;
        }
        SecretKey groupKey = resolveGroupKey(userId, conversationId, info.currentKeyVersion());
        if (groupKey == null) {
            return null;
        }
        try {
            return GroupCrypto.encryptMessage(groupKey, plaintext);
        } catch (GeneralSecurityException e) {
            LOGGER.log(Level.WARNING, "Không mã hoá được tin nhắn cho hội thoại " + conversationId, e);
            return null;
        }
    }

    /** Payload bundled with the current key version, for the client to send to the socket server. */
    record OutboundEncrypted(GroupCrypto.EncryptedPayload payload, int keyVersion) {
    }

    OutboundEncrypted prepareOutbound(int userId, int conversationId, String plaintext) {
        ChatDao.EncryptionInfo info = chatDao.findEncryptionInfo(conversationId);
        if (!info.encrypted()) {
            return null;
        }
        SecretKey groupKey = resolveGroupKey(userId, conversationId, info.currentKeyVersion());
        if (groupKey == null) {
            return null;
        }
        try {
            return new OutboundEncrypted(GroupCrypto.encryptMessage(groupKey, plaintext), info.currentKeyVersion());
        } catch (GeneralSecurityException e) {
            LOGGER.log(Level.WARNING, "Không mã hoá được tin nhắn cho hội thoại " + conversationId, e);
            return null;
        }
    }

    /**
     * Plans a key rotation for a membership change: unencrypted groups
     * return an empty map; encrypted groups return the new wrapped-key map for exactly
     * the post-change member set, or null if a member has no public key.
     */
    Map<Integer, String> planWrappedKeysForActiveAfter(int conversationId, Collection<Integer> activeAfter) {
        if (!isEncrypted(conversationId)) {
            return Map.of();
        }
        return planWrappedKeys(activeAfter);
    }

    boolean isEncrypted(int conversationId) {
        return chatDao.findEncryptionInfo(conversationId).encrypted();
    }

    List<ChatService.MessageSearchHit> decryptHits(int userId, List<ChatService.MessageSearchHit> hits) {
        java.util.ArrayList<ChatService.MessageSearchHit> result = new java.util.ArrayList<>(hits.size());
        for (ChatService.MessageSearchHit hit : hits) {
            if (!hit.encrypted()) {
                result.add(hit);
                continue;
            }
            SecretKey groupKey = resolveGroupKey(userId, hit.conversationId(), hit.keyVersion());
            String plaintext;
            if (groupKey == null) {
                plaintext = UNREADABLE_PLACEHOLDER;
            } else {
                try {
                    plaintext = GroupCrypto.decryptMessage(groupKey, hit.content(), hit.nonce());
                } catch (GeneralSecurityException e) {
                    LOGGER.log(Level.WARNING, "Không giải mã được tin nhắn tìm kiếm " + hit.messageId(), e);
                    plaintext = UNREADABLE_PLACEHOLDER;
                }
            }
            result.add(new ChatService.MessageSearchHit(hit.conversationId(), hit.conversationName(),
                    hit.messageId(), hit.senderId(), hit.senderName(), plaintext, hit.timestamp(), hit.isMe(),
                    true, hit.keyVersion(), hit.nonce()));
        }
        return result;
    }

    /** Giải mã dòng xem trước tin nhắn cuối trong danh sách hội thoại (ciphertext không bao giờ hiện lên UI). */
    List<DummyUserData.DummyContact> decryptContactPreviews(int userId, List<DummyUserData.DummyContact> contacts) {
        java.util.ArrayList<DummyUserData.DummyContact> result = new java.util.ArrayList<>(contacts.size());
        for (DummyUserData.DummyContact contact : contacts) {
            if (!contact.lastMessageEncrypted()) {
                result.add(contact);
                continue;
            }
            SecretKey groupKey = resolveGroupKey(userId, contact.conversationId(), contact.lastMessageKeyVersion());
            String preview;
            if (groupKey == null) {
                preview = UNREADABLE_PLACEHOLDER;
            } else {
                try {
                    preview = GroupCrypto.decryptMessage(groupKey, contact.lastMessage(), contact.lastMessageNonce());
                } catch (GeneralSecurityException e) {
                    LOGGER.log(Level.WARNING, "Không giải mã được xem trước của hội thoại " + contact.conversationId(), e);
                    preview = UNREADABLE_PLACEHOLDER;
                }
            }
            result.add(new DummyUserData.DummyContact(
                    contact.conversationId(), contact.name(), preview, contact.lastTime(), contact.isGroup(),
                    contact.isOnline(), contact.unreadCount(), contact.otherUserId(),
                    true, contact.lastMessageKeyVersion(), contact.lastMessageNonce()));
        }
        return result;
    }

    List<DummyUserData.DummyMessage> decryptForDisplay(int userId, int conversationId,
                                                       List<DummyUserData.DummyMessage> messages) {
        java.util.ArrayList<DummyUserData.DummyMessage> result = new java.util.ArrayList<>(messages.size());
        for (DummyUserData.DummyMessage message : messages) {
            if (!message.encrypted()) {
                result.add(message);
                continue;
            }
            SecretKey groupKey = resolveGroupKey(userId, conversationId, message.keyVersion());
            String plaintext;
            if (groupKey == null) {
                plaintext = UNREADABLE_PLACEHOLDER;
            } else {
                try {
                    plaintext = GroupCrypto.decryptMessage(groupKey, message.content(), message.nonce());
                } catch (GeneralSecurityException e) {
                    LOGGER.log(Level.WARNING, "Không giải mã được tin nhắn " + message.messageId(), e);
                    plaintext = UNREADABLE_PLACEHOLDER;
                }
            }
            result.add(new DummyUserData.DummyMessage(
                    message.messageId(), message.senderId(), message.senderName(), plaintext,
                    message.timestamp(), message.isMe(), true, message.keyVersion(), message.nonce()));
        }
        return result;
    }
}
