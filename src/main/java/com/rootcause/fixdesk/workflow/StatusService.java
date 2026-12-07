package com.rootcause.fixdesk.workflow;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStatus;

/**
 * The ticket lifecycle (Module 4): start, resolve, close, confirm, reopen and rate.
 * Any change that is not listed here is refused. Every method loads the ticket and
 * checks who is asking before it returns or changes anything; a refused attempt is
 * audited. Every accepted status change writes one history row and one audit row.
 *
 * <p>Unless said otherwise a method throws
 * {@link com.rootcause.fixdesk.common.NotFoundException} when the ticket does not exist,
 * {@link com.rootcause.fixdesk.common.ForbiddenException} when the actor may not see the
 * ticket or may not make this change, and
 * {@link com.rootcause.fixdesk.ticket.TicketStateException} when the ticket's status does
 * not allow the change, or changed in the meantime.
 */
public interface StatusService {

    /**
     * The status actions this viewer may use and the status timeline, for the ticket page.
     *
     * @param ip the caller's address, recorded when the viewer is refused
     */
    TicketWorkflowView panel(SessionUser viewer, long ticketId, String ip);

    /**
     * A staff member moves the ticket on.
     * <ul>
     * <li>IN_PROGRESS: start an OPEN ticket. A technician takes a ticket that is theirs or
     *     that nobody is assigned to; an admin starts any. The assignee goes from ON_DUTY to BUSY.</li>
     * <li>RESOLVED: the assigned technician or an admin resolves a ticket IN_PROGRESS, with a
     *     note of 5 to 500 characters. A technician with no other ticket in progress goes back
     *     to ON_DUTY.</li>
     * <li>CLOSED: an admin closes a RESOLVED ticket, with an optional note.</li>
     * </ul>
     *
     * @param to         the status asked for; any other value is refused
     * @param noteOrNull the resolution note, or the admin's optional closing note
     * @throws IllegalArgumentException when the note is missing or has the wrong length
     */
    void changeStatus(SessionUser actor, long ticketId, TicketStatus to, String noteOrNull, String ip);

    /** The reporter confirms the fix: RESOLVED to CLOSED. */
    void confirm(SessionUser actor, long ticketId, String ip);

    /**
     * The reporter says the problem is not fixed: RESOLVED back to IN_PROGRESS with
     * the same assignee, who goes from ON_DUTY to BUSY again.
     *
     * @param reason 5 to 500 characters, kept in the status history
     * @throws IllegalArgumentException when the reason is missing or has the wrong length
     */
    void reopen(SessionUser actor, long ticketId, String reason, String ip);

    /**
     * The reporter rates a CLOSED ticket, once.
     *
     * @param rating        1 to 5
     * @param commentOrNull at most 500 characters
     * @throws IllegalArgumentException when the rating or the comment is out of range
     */
    void rate(SessionUser actor, long ticketId, int rating, String commentOrNull, String ip);

    /**
     * After the reporter cancelled a ticket (Module 2): when the ticket was IN_PROGRESS
     * and its technician has no other ticket in progress, the technician goes back to
     * ON_DUTY. Runs after the cancel has committed, in a transaction of its own.
     * Never refuses: there is no actor to refuse.
     *
     * @param fromStatus the status the ticket had before it was cancelled
     * @param assigneeId the technician who was assigned, or null
     */
    void releaseAfterCancel(long ticketId, String fromStatus, Long assigneeId);

    /**
     * For IncidentService, once for each ticket linked to an incident that is being
     * resolved: starts the ticket when it is OPEN, then resolves it with the note.
     * It does not change anyone's duty status; the caller settles that at the end,
     * and locks the rows of the staff concerned before the first call.
     *
     * @return true when the ticket is RESOLVED now; false when it was skipped because the
     *         actor may not work on it, it is not linked to this incident, or its status is
     *         neither OPEN nor IN_PROGRESS. Never throws for those.
     * @throws IllegalArgumentException                          when the note is missing or has the wrong length
     * @throws com.rootcause.fixdesk.ticket.TicketStateException when a ticket this call started could not be
     *                                                           resolved; the whole transaction of the caller
     *                                                           is rolled back, so nothing was changed
     */
    boolean resolveForIncident(SessionUser actor, long ticketId, long incidentId, String note, String ip);
}
