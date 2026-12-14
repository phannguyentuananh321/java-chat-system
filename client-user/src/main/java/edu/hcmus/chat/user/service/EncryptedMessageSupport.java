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
 * Mã hoá/giải mã phía client cho nhóm đã bật mã hoá. Máy chủ (và DB) chỉ
 * thấy ciphertext cùng khoá nhóm đã bọc bằng public key của từng thành
 * viên; plaintext và khoá nhóm dạng rõ chỉ tồn tại trong bộ nhớ của
 * người dùng hiện tại (xem {@link UserKeyHolder}).
 */
class EncryptedMessageSupport {

    private static final Logger LOGGER = Logger.getLogger(EncryptedMessageSupport.class.getName());
    static final String UNREADABLE_PLACEHOLDER = "[Tin nhắn đã mã hoá]";

    private final ChatDao chatDao;

    EncryptedMessageSupport(ChatDao chatDao) {
        this.chatDao = Objects.requireNonNull(chatDao, "chatDao");
    }

    /**
     * Sinh khoá nhóm mới và bọc nó cho từng thành viên trong danh sách.
     *
     * @return bản đồ userId -> khoá đã bọc, hoặc null nếu có thành viên
     *         chưa có public key (khi đó không tạo được nhóm/xoay khoá an toàn)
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

    /** Phiên bản kèm thông tin phiên bản khoá hiện tại, để client gửi lên máy chủ socket. */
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
     * Lập kế hoạch xoay khoá cho một thay đổi thành viên: nhóm không mã hoá
     * trả map rỗng; nhóm mã hoá trả bản đồ khoá mới đã bọc cho đúng tập
     * thành viên sau thay đổi, hoặc null nếu có thành viên chưa có public key.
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
