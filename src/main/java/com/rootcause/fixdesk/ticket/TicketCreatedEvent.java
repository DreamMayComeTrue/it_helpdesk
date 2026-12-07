package com.rootcause.fixdesk.ticket;

/**
 * Published inside the transaction that saved a new ticket. Module 3 listens for it
 * after the commit and starts the assessment; this package never imports triage code.
 * With no listener the ticket simply stays PENDING. Carries ids only, never ticket text.
 */
public record TicketCreatedEvent(long ticketId, long reporterId, boolean formInDanger) {
}
