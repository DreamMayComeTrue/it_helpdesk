package com.rootcause.fixdesk.ticket;

import jakarta.validation.constraints.Size;

/** The optional reason given when the reporter cancels a ticket. Kept in ticket_status_history.note. */
public class CancelForm {

    @Size(max = 500, message = "Reason must be at most 500 characters.")
    private String reason;

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
