package edu.hcmus.chat.admin.model;

import java.time.LocalDateTime;

/**
 * A group chat (conversation_type = GROUP), with the creator's username and
 * how many people are in it right now.
 */
public record GroupRecord(
        int conversationId,
        String title,
        String createdByUsername,
        LocalDateTime createdAt,
        int memberCount
) {}
