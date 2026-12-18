package edu.hcmus.chat.admin.model;

import edu.hcmus.chat.common.model.MemberRole;

import java.time.LocalDateTime;

/**
 * One member of a group (a row of conversation_members), joined with the user's names.
 * role tells a group admin apart from a normal member.
 */
public record GroupMemberRecord(
        int userId,
        String username,
        String fullName,
        MemberRole role,
        LocalDateTime joinedAt
) {}
