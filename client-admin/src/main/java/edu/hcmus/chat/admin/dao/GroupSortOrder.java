package edu.hcmus.chat.admin.dao;

/**
 * How the group list is sorted (admin requirement 3a).
 * Each value maps to a fixed ORDER BY in GroupDao.
 */
public enum GroupSortOrder {
    TITLE,
    CREATED_NEWEST
}
