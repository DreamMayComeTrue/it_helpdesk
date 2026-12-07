package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

/**
 * One row of ai_actions with what is needed to decide who may see it: the
 * reporter, the assignee and the status of its ticket. The payload is not read.
 *
 * @param channel        PHONE or WEB once somebody decided; null before
 * @param approvedByName the person who decided, or null
 */
public record AiActionRecord(long id, long ticketId, String actionType, String status, String channel,
                             LocalDateTime proposedAt, LocalDateTime expiresAt, LocalDateTime decidedAt,
                             LocalDateTime executedAt, String approvedByName, long reporterId, Long assigneeId,
                             String ticketStatus) {
}
