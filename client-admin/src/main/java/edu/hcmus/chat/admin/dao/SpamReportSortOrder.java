package edu.hcmus.chat.admin.dao;

/**
 * How the spam report list is sorted (admin requirement 4a).
 * Each value maps to a fixed ORDER BY in SpamReportDao.
 */
public enum SpamReportSortOrder {
    NEWEST,
    REPORTED_USERNAME
}
