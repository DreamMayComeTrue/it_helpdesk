package com.rootcause.fixdesk.audit;

import java.time.LocalDateTime;

/**
 * One row of audit_log as the audit pages show it, with the name and the role of
 * the actor. The detail is text written by the application and may quote what a
 * person typed (an email in LOGIN_FAILED): show it with th:text only.
 *
 * @param actorId   null when the system acted or nobody was logged in
 * @param actorName null when there is no actor
 * @param actorRole null when there is no actor
 */
public record AuditRow(long id, LocalDateTime createdAt, Long actorId, String actorName, String actorRole,
                       String action, String entityType, Long entityId, String detail, String ipAddress) {

    /** True when the row is about one ticket, so the page can link to that ticket's audit history. */
    public boolean ticketLink() {
        return "TICKET".equals(entityType) && entityId != null;
    }
}
