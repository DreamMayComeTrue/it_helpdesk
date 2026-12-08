package com.rootcause.fixdesk.audit;

import java.time.LocalDateTime;

/**
 * One row of escalations on the audit history of a ticket.
 *
 * @param contactedName    null when nobody in particular was contacted
 * @param acknowledgedAt   null while nobody has acknowledged it
 * @param acknowledgedName null while nobody has acknowledged it
 */
public record EscalationRow(long id, String level, int step, String channel, String contactedName,
                            LocalDateTime sentAt, LocalDateTime acknowledgedAt, String acknowledgedName) {
}
