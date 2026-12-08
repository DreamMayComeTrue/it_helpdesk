package com.rootcause.fixdesk.triage;

/**
 * One row of the queue page: the ticket with what the ranking worked out for it.
 *
 * @param effectiveScore the stored score (0 while PENDING) plus the aging points; it decides the
 *                       order and may be above 100, so pages show {@link #shownScore()} instead
 * @param agingPoints    the points for waiting time, already inside effectiveScore
 * @param colour         how long the ticket has waited against the limits of its priority
 * @param waitingText    the waiting time in words, for example "2 h 15 min"
 * @param unverified     a life-safety ticket whose text does not confirm the reporter's answer
 * @param canStart       this viewer may start work on the ticket from the queue
 */
public record QueueRow(QueueRowData ticket, int effectiveScore, int agingPoints, WaitingColour colour,
                       String waitingText, boolean unverified, boolean canStart) {

    /** A score is a number from 0 to 100; no page shows more. */
    public static final int MAX_SHOWN_SCORE = 100;

    /** For a ticket that waits: the effective score, shown as 100 at most. The order still uses the full value. */
    public int shownScore() {
        return Math.min(MAX_SHOWN_SCORE, effectiveScore);
    }

    /**
     * For a ticket in progress: the stored score alone (0 while PENDING), shown as 100 at
     * most. Aging is a bonus for waiting and is not added once work has started.
     */
    public int storedScore() {
        Integer stored = ticket.priorityScore();
        return stored == null ? 0 : Math.min(MAX_SHOWN_SCORE, stored);
    }

    /** The same row with the start button decided for one viewer. */
    public QueueRow withCanStart(boolean allowed) {
        return new QueueRow(ticket, effectiveScore, agingPoints, colour, waitingText, unverified, allowed);
    }

    public long id() {
        return ticket.id();
    }
}
