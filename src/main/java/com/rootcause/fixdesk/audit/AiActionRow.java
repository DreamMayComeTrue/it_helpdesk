package com.rootcause.fixdesk.audit;

import java.time.LocalDateTime;

/**
 * One row of ai_actions on the audit history of a ticket. The payload of the
 * proposal is never read here.
 *
 * @param channel        PHONE or WEB; may be null
 * @param decidedAt      null while the proposal waits
 * @param executedAt     null unless the action was carried out
 * @param approvedByName the person who decided; null while the proposal waits
 */
public record AiActionRow(long id, String actionType, String status, String channel, LocalDateTime proposedAt,
                          LocalDateTime expiresAt, LocalDateTime decidedAt, LocalDateTime executedAt,
                          String approvedByName) {
}
