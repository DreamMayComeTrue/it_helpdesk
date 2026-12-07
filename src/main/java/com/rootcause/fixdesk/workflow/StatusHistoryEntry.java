package com.rootcause.fixdesk.workflow;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.ticket.TicketStatus;

/**
 * One row of the status timeline on the ticket page.
 *
 * @param fromStatus null for the row written when the ticket was reported
 * @param note       the resolution note, the reopen or cancel reason, or null
 */
public record StatusHistoryEntry(String fromStatus, String toStatus, String changedByName, String note,
                                 LocalDateTime changedAt) {

    /** The text shown for the status before the change; "New" for a ticket that was just reported. */
    public String fromLabel() {
        return fromStatus == null ? "New" : TicketStatus.labelOf(fromStatus);
    }

    public String toLabel() {
        return TicketStatus.labelOf(toStatus);
    }
}
