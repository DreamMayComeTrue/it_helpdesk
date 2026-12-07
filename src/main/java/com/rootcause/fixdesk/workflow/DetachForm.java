package com.rootcause.fixdesk.workflow;

import jakarta.validation.constraints.NotNull;

/** The ticket whose "Detach" button was pressed on an incident page. The incident comes from the URL. */
public class DetachForm {

    public static final String TICKET_REQUIRED = "Choose a ticket to detach.";

    @NotNull(message = TICKET_REQUIRED)
    private Long ticketId;

    public Long getTicketId() {
        return ticketId;
    }

    public void setTicketId(Long ticketId) {
        this.ticketId = ticketId;
    }
}
