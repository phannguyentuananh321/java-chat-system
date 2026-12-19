package edu.hcmus.chat.admin.model;

import java.time.LocalDateTime;

/**
 * One login (a row of user_sessions), joined with the user's names.
 * The three columns admin requirement 2 asks for: time, username, full name.
 */
public record LoginRecord(
        long sessionId,
        int userId,
        String username,
        String fullName,
        LocalDateTime loginAt
) {}
