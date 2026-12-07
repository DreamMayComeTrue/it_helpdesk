package com.rootcause.fixdesk.triage;

/**
 * One row of the queue page: the ticket with what the ranking worked out for it.
 *
 * @param effectiveScore the stored score (0 while PENDING) plus the aging points
 * @param agingPoints    the points for waiting time, already inside effectiveScore
 * @param colour         how long the ticket has waited against the limits of its priority
 * @param waitingText    the waiting time in words, for example "2 h 15 min"
 * @param unverified     a life-safety ticket whose text does not confirm the reporter's answer
 * @param canStart       this viewer may start work on the ticket from the queue
 */
public record QueueRow(QueueRowData ticket, int effectiveScore, int agingPoints, WaitingColour colour,
                       String waitingText, boolean unverified, boolean canStart) {

    /** The same row with the start button decided for one viewer. */
    public QueueRow withCanStart(boolean allowed) {
        return new QueueRow(ticket, effectiveScore, agingPoints, colour, waitingText, unverified, allowed);
    }

    public long id() {
        return ticket.id();
    }
}
