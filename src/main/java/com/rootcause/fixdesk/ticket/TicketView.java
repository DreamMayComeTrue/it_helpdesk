package com.rootcause.fixdesk.ticket;

import java.time.LocalDateTime;

/**
 * What the ticket detail page shows, built by TicketService after the access
 * check. canEdit and canCancel are decided for the person looking at the page.
 */
public record TicketView(long id, String title, String description, String status, String priority,
                         String urgencyLevel, String categoryName, String locationName,
                         String locationBuilding, boolean locationCritical, String locationCriticalNote,
                         String reporterName, String assigneeName, boolean formInDanger,
                         boolean formHasAlternative, LocalDateTime createdAt, LocalDateTime updatedAt,
                         boolean canEdit, boolean canCancel, boolean hasAttachment,
                         String campusSecurityPhone) {

    public String statusLabel() {
        return TicketStatus.labelOf(status);
    }

    /** True for CLOSED and CANCELLED. */
    public boolean statusFinal() {
        return TicketStatus.CLOSED.name().equals(status) || TicketStatus.CANCELLED.name().equals(status);
    }
}
