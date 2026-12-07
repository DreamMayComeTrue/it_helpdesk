package com.rootcause.fixdesk.workflow;

import com.rootcause.fixdesk.ticket.TicketStatus;

/**
 * A ticket linked to an incident, as the incident page shows it to one viewer.
 * A technician who may not view the ticket gets its number and status only:
 * the title, the priority and the assignee are null and {@code viewable} is false.
 */
public record LinkedTicketRow(long id, String titleOrNull, String status, String priority, String assigneeName,
                              boolean viewable) {

    public String statusLabel() {
        return TicketStatus.labelOf(status);
    }
}
