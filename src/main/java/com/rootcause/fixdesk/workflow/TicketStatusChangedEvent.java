package com.rootcause.fixdesk.workflow;

/**
 * Published inside the transaction that changed a ticket's status, once for each
 * row written to the status history. Module 5 listens for it after the commit to
 * notify the right people. Carries ids and status names only, never a note.
 */
public record TicketStatusChangedEvent(long ticketId, String fromStatus, String toStatus, long actorId) {
}
