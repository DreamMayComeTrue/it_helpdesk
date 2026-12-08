package com.rootcause.fixdesk.comment;

import java.time.LocalDateTime;

/** What an acknowledgement needs to know about one escalations row. Internal to the service layer. */
public record EscalationRef(long id, long ticketId, String level, LocalDateTime acknowledgedAt) {
}
