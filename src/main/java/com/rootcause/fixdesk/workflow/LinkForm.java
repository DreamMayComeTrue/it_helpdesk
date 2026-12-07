package com.rootcause.fixdesk.workflow;

import jakarta.validation.constraints.NotNull;

/** The ticket chosen in the "Link a ticket" list of an incident. The incident comes from the URL. */
public class LinkForm {

    public static final String TICKET_REQUIRED = "Choose a ticket to link.";
    public static final String TICKET_UNKNOWN = "Choose a ticket from the list.";

    @NotNull(message = TICKET_REQUIRED)
    private Long ticketId;

    public Long getTicketId() {
        return ticketId;
    }

    public void setTicketId(Long ticketId) {
        this.ticketId = ticketId;
    }
}
