package com.rootcause.fixdesk.workflow;

/**
 * A ticket linked to an incident, as the database has it. Internal to the service
 * layer: the page gets {@link LinkedTicketRow}, which leaves the title out for a
 * technician who may not view the ticket.
 */
public record LinkedTicket(long id, String title, String status, String priority, long reporterId,
                           Long assigneeId, String assigneeName) {
}
