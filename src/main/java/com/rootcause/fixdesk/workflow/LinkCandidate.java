package com.rootcause.fixdesk.workflow;

import com.rootcause.fixdesk.ticket.TicketStatus;

/**
 * A ticket that can be linked to an incident by the person looking at the page:
 * OPEN or IN_PROGRESS, in no incident yet, and theirs to work on.
 */
public record LinkCandidate(long id, String title, String status, String locationLabel, String categoryName) {

    /** The text of one choice in the "Link a ticket" list. */
    public String label() {
        return "#" + id + " " + title + " (" + categoryName + ", " + locationLabel + ", "
                + TicketStatus.labelOf(status) + ")";
    }
}
