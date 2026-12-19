package edu.hcmus.chat.admin.model;

import edu.hcmus.chat.common.model.ReportStatus;

import java.time.LocalDateTime;

/**
 * One row of spam_reports, with both usernames filled in.
 * reason is null when the user app sent the report without one.
 */
public record SpamReportRecord(
        int reportId,
        LocalDateTime createdAt,
        String reporterUsername,
        int reportedUserId,
        String reportedUsername,
        String reason,
        ReportStatus status
) {}
