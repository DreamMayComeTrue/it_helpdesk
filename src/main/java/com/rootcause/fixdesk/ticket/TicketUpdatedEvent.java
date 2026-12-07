package com.rootcause.fixdesk.ticket;

/**
 * Published inside the transaction that saved an edit by the reporter, so Module 3
 * can assess the ticket again after the commit. Carries the id only.
 */
public record TicketUpdatedEvent(long ticketId) {
}
