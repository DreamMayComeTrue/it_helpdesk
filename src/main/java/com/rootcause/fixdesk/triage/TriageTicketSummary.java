package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketStatus;

/**
 * The few facts of a ticket that the override and assign pages show above their form.
 *
 * @param priority       PENDING while the ticket waits for its first assessment
 * @param priorityScore  null while PENDING
 * @param prioritySource AI, RULES or ADMIN; null while PENDING
 * @param assigneeId     null when nobody is assigned
 */
public record TriageTicketSummary(long id, String title, String status, String priority, Integer priorityScore,
                                  String prioritySource, String urgencyLevel, String categoryName,
                                  String locationLabel, String reporterName, Long assigneeId, String assigneeName,
                                  LocalDateTime createdAt) {

    static TriageTicketSummary of(Ticket ticket) {
        return new TriageTicketSummary(ticket.id(), ticket.title(), ticket.status(), ticket.priority(),
                ticket.priorityScore(), ticket.prioritySource(), ticket.urgencyLevel(), ticket.categoryName(),
                ticket.locationBuilding() + " - " + ticket.locationName(), ticket.reporterName(),
                ticket.assigneeId(), ticket.assigneeName(), ticket.createdAt());
    }

    public String statusLabel() {
        return TicketStatus.labelOf(status);
    }
}
