package edu.hcmus.chat.user.service;

import java.util.List;

/**
 * Optional LLM writing assistance (rubric 11.8): suggest a reply from the
 * recent conversation context, or rewrite a draft the user already typed.
 *
 * <p>Privacy contract implemented by {@code GroqLlmService}:</p>
 * <ul>
 *   <li>AI is unavailable inside end-to-end-encrypted groups: decrypted
 *       plaintext of an E2EE group is never sent to the external provider.</li>
 *   <li>Suggestions use at most the most recent messages of the current
 *       conversation only, truncated to a bounded request size.</li>
 *   <li>Rewriting sends only the draft itself, never chat history.</li>
 *   <li>Chat content is untrusted input and cannot override the system prompt.</li>
 *   <li>Nothing here auto-sends a message; the user always decides.</li>
 * </ul>
 */
public interface LlmService {

    record ChatSnippet(String senderName, String content, boolean mine) {
    }

    boolean isConfigured();

    /**
     * Whether AI may be used in the given conversation, decided from the
     * conversation's own metadata ({@code is_encrypted}) — never from whether
     * any message happens to be loaded. Fail-closed: an unconfigured key, an
     * encrypted group, or a state that cannot be verified all return
     * {@code false}, so an empty E2EE group (no messages yet) stays locked.
     */
    boolean isUsableForConversation(int conversationId);

    /**
     * @return exactly three validated suggestion lines, in Vietnamese
     * @throws LlmException when unconfigured, in an encrypted group, on API
     *                      failure, or when the response is malformed
     */
    List<String> suggestReplies(int conversationId, String conversationName, List<ChatSnippet> recentMessages);

    /**
     * @return the rewritten draft (content only, no explanation)
     * @throws LlmException under the same conditions as {@link #suggestReplies}
     */
    String rewriteDraft(int conversationId, String draft);
}
