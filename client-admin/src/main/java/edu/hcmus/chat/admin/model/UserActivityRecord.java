package edu.hcmus.chat.admin.model;

import java.time.LocalDateTime;

/**
 * Activity of one user inside a time range (admin requirement 8):
 * - appOpens: logins (rows of user_sessions) started in the range
 * - chattedWithUsers: different people the user sent a direct message to
 * - chattedInGroups: different groups the user sent a message in
 */
public record UserActivityRecord(
        int userId,
        String username,
        String fullName,
        LocalDateTime createdAt,
        int appOpens,
        int chattedWithUsers,
        int chattedInGroups
) {}
