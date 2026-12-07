package com.rootcause.fixdesk.workflow;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * Incidents (Module 4): several tickets about the same fault, handled together.
 * Every method is for staff and checks that itself; RoleGuard is only the first
 * lock. A technician links, detaches and resolves only tickets they may work on.
 *
 * <p>Every method throws {@link com.rootcause.fixdesk.common.ForbiddenException} when the
 * actor is not a technician or an admin.
 */
public interface IncidentService {

    /** Every incident: open ones first, then newest first. */
    List<IncidentSummary> list(SessionUser actor);

    /**
     * Groups of tickets that look like one fault: the same location and category,
     * reported close in time, and in no incident yet. A technician gets only the
     * tickets they may work on. Nothing is linked by a suggestion.
     */
    List<IncidentSuggestion> suggestions(SessionUser actor);

    /** The choices on the new-incident form: the visible locations and the tickets this person could link. */
    IncidentFormOptions formOptions(SessionUser actor);

    /**
     * Creates an OPEN incident and links each listed ticket the actor may work on.
     * A listed ticket that is missing, not theirs to work on, finished or already in
     * an incident is left out without an error. One that exists but is not theirs to
     * work on is audited as a refused attempt.
     *
     * @param title            5 to 150 characters
     * @param locationIdOrNull a visible location, or null for no location
     * @param ticketIds        the tickets to link, at most 50; may be null or empty
     * @return the new incident's id
     * @throws IllegalArgumentException when the title has the wrong length, the location is
     *                                  unknown or hidden, or more than 50 tickets are listed
     */
    long create(SessionUser actor, String title, Long locationIdOrNull, List<Long> ticketIds, String ip);

    /**
     * The incident page for this viewer. A linked ticket the viewer may not see is
     * listed by its number and status only.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException when the incident does not exist
     */
    IncidentDetail detail(SessionUser actor, long incidentId);

    /**
     * Links one ticket to an OPEN incident. The ticket must be OPEN or IN_PROGRESS
     * and in no incident yet.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException    when the incident or the ticket does not exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException   when the actor may not work on the ticket (audited)
     * @throws com.rootcause.fixdesk.ticket.TicketStateException when the incident is resolved, or the ticket is
     *                                                           finished or already in an incident
     */
    void link(SessionUser actor, long incidentId, long ticketId, String ip);

    /**
     * Detaches a ticket that was grouped wrongly from an OPEN incident. It keeps its
     * status and history and continues as a normal ticket.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException    when the incident or the ticket does not exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException   when the actor may not work on the ticket (audited)
     * @throws com.rootcause.fixdesk.ticket.TicketStateException when the incident is resolved, or the ticket is not
     *                                                           linked to this incident
     */
    void detach(SessionUser actor, long incidentId, long ticketId, String ip);

    /**
     * Resolves every linked ticket that is OPEN or IN_PROGRESS and that the actor may
     * work on, each with the note and its own history rows. The others are skipped.
     * The incident itself becomes RESOLVED only when no linked ticket is left OPEN
     * or IN_PROGRESS. Each reporter still confirms, reopens and rates their own ticket.
     *
     * @param note 5 to 500 characters, the resolution note of every ticket
     * @return how many tickets were resolved and how many were skipped, and whether the incident
     *         itself is RESOLVED now
     * @throws com.rootcause.fixdesk.common.NotFoundException    when the incident does not exist
     * @throws com.rootcause.fixdesk.ticket.TicketStateException when the incident is already resolved, or the
     *                                                           tickets changed while they were resolved
     *                                                           (then nothing at all was changed)
     * @throws IllegalArgumentException                          when the note has the wrong length
     */
    IncidentResolveResult resolveAll(SessionUser actor, long incidentId, String note, String ip);
}
