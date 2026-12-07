package com.rootcause.fixdesk.ticket;

import java.time.LocalDateTime;

/** One row of the My Tickets list. */
public record TicketSummary(long id, String title, String status, String priority, String urgencyLevel,
                            String categoryName, String locationName, String building,
                            LocalDateTime createdAt, LocalDateTime updatedAt) {

    public String statusLabel() {
        return TicketStatus.labelOf(status);
    }
}
