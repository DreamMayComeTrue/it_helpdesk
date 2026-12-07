package com.rootcause.fixdesk.ticket;

/** The values of tickets.status. CLOSED and CANCELLED are final: nothing moves a ticket out of them. */
public enum TicketStatus {

    OPEN("Open"),
    IN_PROGRESS("In progress"),
    RESOLVED("Resolved"),
    CLOSED("Closed"),
    CANCELLED("Cancelled");

    private final String label;

    TicketStatus(String label) {
        this.label = label;
    }

    /** The text shown to people. */
    public String label() {
        return label;
    }

    public boolean isFinal() {
        return this == CLOSED || this == CANCELLED;
    }

    /** Label for a value read from the database; an unknown value is shown as it is. */
    public static String labelOf(String status) {
        for (TicketStatus known : values()) {
            if (known.name().equals(status)) {
                return known.label;
            }
        }
        return status;
    }
}
