package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

/**
 * One line of the AI actions page. The payload of an action is never part of it.
 *
 * @param status        PENDING, APPROVED, REJECTED, EXPIRED or EXECUTED; a PENDING action
 *                      whose time ran out is already EXPIRED here
 * @param decidedByName the person who approved or rejected it, or null
 */
public record AiActionRow(long id, long ticketId, String actionType, String status, LocalDateTime proposedAt,
                          LocalDateTime expiresAt, String decidedByName) {

    public static final String PENDING = "PENDING";
    public static final String EXPIRED = "EXPIRED";

    /** The text shown for the action type. An unknown type is never printed as it is. */
    public String actionLabel() {
        if (actionType == null) {
            return "Other";
        }
        return switch (actionType) {
            case "ACKNOWLEDGE" -> "Acknowledge the alert";
            case "ACCEPT" -> "Accept the ticket";
            case "ASSIGN" -> "Assign the ticket";
            case "LINK_INCIDENT" -> "Link to an incident";
            case "ADD_NOTE" -> "Add a note";
            default -> "Other";
        };
    }

    /** The text shown for the status. */
    public String statusLabel() {
        if (status == null) {
            return "Unknown";
        }
        return switch (status) {
            case PENDING -> "Waiting for approval";
            case "APPROVED" -> "Approved";
            case "REJECTED" -> "Rejected";
            case EXPIRED -> "Expired";
            case "EXECUTED" -> "Done";
            default -> "Unknown";
        };
    }
}
