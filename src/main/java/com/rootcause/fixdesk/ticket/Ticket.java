package com.rootcause.fixdesk.ticket;

import java.time.LocalDateTime;

/**
 * One row of the tickets table with the names it joins to. Internal to the
 * service layer: never bound from a form and never sent to a view (pages get
 * TicketView or TicketSummary).
 */
public record Ticket(long id, String title, String description, long categoryId, long locationId,
                     Long incidentId, long reporterId, Long assigneeId, String status, String priority,
                     Integer priorityScore, String prioritySource, String urgencyLevel,
                     boolean formInDanger, boolean formHasAlternative, String resolutionNote,
                     Integer rating, String attachmentPath, LocalDateTime createdAt,
                     LocalDateTime updatedAt, LocalDateTime closedAt, String categoryName,
                     String locationName, String locationBuilding, String reporterName,
                     String assigneeName) {
}
