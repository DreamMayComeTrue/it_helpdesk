package com.rootcause.fixdesk.comment;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.ticket.TicketStatus;

/**
 * One row of the escalations table as the alerts page shows it: who was
 * contacted about which ticket, and who acknowledged it. It carries the ticket's
 * number, status and location but never its title or description, because a
 * staff member who sees the alert may not be allowed to open that ticket.
 *
 * @param level         LIFE_SAFETY or ACCESS_CRITICAL
 * @param contactedName the person who was contacted, or null when nobody could be
 */
public record AlertRow(long escalationId, long ticketId, String level, int step, String channel,
                       LocalDateTime sentAt, String contactedName, LocalDateTime acknowledgedAt,
                       String acknowledgedByName, String ticketStatus, String locationBuilding,
                       String locationName) {

    /** Nobody has acknowledged it and the ticket is still OPEN or IN_PROGRESS. */
    public boolean waiting() {
        return acknowledgedAt == null
                && (TicketStatus.OPEN.name().equals(ticketStatus)
                || TicketStatus.IN_PROGRESS.name().equals(ticketStatus));
    }

    /** The level as words; an unknown value is shown as "Urgent". */
    public String levelLabel() {
        if ("LIFE_SAFETY".equals(level)) {
            return "Life safety";
        }
        if ("ACCESS_CRITICAL".equals(level)) {
            return "Access critical";
        }
        return "Urgent";
    }

    public boolean lifeSafety() {
        return "LIFE_SAFETY".equals(level);
    }

    public String locationLabel() {
        return locationBuilding + " - " + locationName;
    }

    public String ticketStatusLabel() {
        return TicketStatus.labelOf(ticketStatus);
    }
}
