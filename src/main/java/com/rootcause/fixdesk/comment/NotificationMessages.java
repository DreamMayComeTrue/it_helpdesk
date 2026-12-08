package com.rootcause.fixdesk.comment;

/**
 * Every notification text. Each is a fixed sentence with the ticket number and,
 * for a comment, the name of its author. Nothing here ever takes a title, a
 * description, a note, a reason or the text of a comment.
 */
final class NotificationMessages {

    /** users.name is VARCHAR(100); a message must fit notifications.message, VARCHAR(255). */
    private static final int NAME_MAX = 100;

    private static final String OPEN = "OPEN";
    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final String RESOLVED = "RESOLVED";
    private static final String CLOSED = "CLOSED";
    private static final String LIFE_SAFETY = "LIFE_SAFETY";

    private NotificationMessages() {
    }

    /** For the technician who got the ticket. */
    static String assignedToYou(long ticketId) {
        return "Ticket #" + ticketId + " was assigned to you.";
    }

    /** For the reporter. */
    static String assignedToTechnician(long ticketId) {
        return "Ticket #" + ticketId + " was assigned to a technician.";
    }

    /**
     * @param byReporter true when the reporter made the change (a confirmed fix closes the ticket)
     * @return the sentence for this change, or null when nobody is told about it
     */
    static String statusChanged(String fromStatus, String toStatus, long ticketId, boolean byReporter) {
        if (OPEN.equals(fromStatus) && IN_PROGRESS.equals(toStatus)) {
            return "Work has started on ticket #" + ticketId + ".";
        }
        if (IN_PROGRESS.equals(fromStatus) && RESOLVED.equals(toStatus)) {
            return "Ticket #" + ticketId + " was resolved. Please confirm the fix or reopen it.";
        }
        if (RESOLVED.equals(fromStatus) && CLOSED.equals(toStatus)) {
            return byReporter
                    ? "The reporter confirmed the fix for ticket #" + ticketId + "."
                    : "Ticket #" + ticketId + " was closed.";
        }
        if (RESOLVED.equals(fromStatus) && IN_PROGRESS.equals(toStatus)) {
            return "Ticket #" + ticketId + " was reopened by the reporter.";
        }
        return null;
    }

    static String cancelled(long ticketId) {
        return "Ticket #" + ticketId + " was cancelled by the reporter.";
    }

    /** The author's name is the only user text in any message; pages show it with th:text. */
    static String commented(String authorName, long ticketId) {
        String name = authorName == null || authorName.isBlank() ? "Someone" : authorName.trim();
        if (name.length() > NAME_MAX) {
            name = name.substring(0, NAME_MAX);
        }
        return name + " commented on ticket #" + ticketId + ".";
    }

    /**
     * @param level    LIFE_SAFETY or ACCESS_CRITICAL
     * @param verified false for a life-safety ticket whose text does not confirm the reporter's answer
     */
    static String urgent(long ticketId, String level, boolean verified) {
        String what;
        if (LIFE_SAFETY.equals(level)) {
            what = verified ? "life safety" : "life safety, not yet verified";
        } else {
            what = "access critical";
        }
        return "Urgent: ticket #" + ticketId + " needs attention now (" + what + ").";
    }
}
