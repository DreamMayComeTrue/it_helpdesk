package com.rootcause.fixdesk.ticket;

/**
 * Published inside the transaction that cancelled a ticket. Module 4 listens for it
 * after the commit and frees the technician who was working on the ticket; this
 * package never imports workflow code. Carries ids and the old status only.
 *
 * @param fromStatus the status the ticket had before: OPEN or IN_PROGRESS
 * @param assigneeId the assigned technician, or null when nobody was assigned
 */
public record TicketCancelledEvent(long ticketId, long reporterId, String fromStatus, Long assigneeId) {
}
