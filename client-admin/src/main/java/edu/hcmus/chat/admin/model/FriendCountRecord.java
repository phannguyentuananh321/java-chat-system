package edu.hcmus.chat.admin.model;

import java.time.LocalDateTime;

/**
 * Friend counts of one user (admin requirement 7).
 * friendsWithFriendsOfFriends counts everyone within two steps (friends and their
 * friends), each person once, not counting the user.
 */
public record FriendCountRecord(
        int userId,
        String username,
        String fullName,
        LocalDateTime createdAt,
        int directFriends,
        int friendsWithFriendsOfFriends
) {}
