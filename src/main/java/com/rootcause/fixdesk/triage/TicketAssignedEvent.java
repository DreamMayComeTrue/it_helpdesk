package com.rootcause.fixdesk.triage;

/**
 * Published inside the transaction that assigned a ticket to a technician.
 * Module 5 listens for it after the commit to notify the technician. Ids only.
 */
public record TicketAssignedEvent(long ticketId, long technicianId, long actorId) {
}
