package com.rootcause.fixdesk.comment;

/**
 * The status and the stored urgency of a ticket, read under a row lock when an
 * alert is about to start. Internal to the service layer.
 */
public record TicketUrgencyState(long id, String status, String urgencyLevel) {
}
