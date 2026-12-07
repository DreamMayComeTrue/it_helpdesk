package com.rootcause.fixdesk.ticket;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * Ticket submission (Module 2). Every method that takes a ticket id loads the
 * ticket and checks who is asking before it returns or changes anything.
 */
public interface TicketService {

    /** The choices for a new ticket: every category, the locations that are not hidden, the security number. */
    TicketFormOptions newFormOptions();

    /**
     * Saves a new OPEN ticket reported by the actor, with priority PENDING, and
     * announces it with a {@link TicketCreatedEvent}.
     *
     * @return the new ticket's id
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not a USER
     * @throws IllegalArgumentException when the category is unknown, the location is unknown or
     *                                  hidden, or a required value is missing
     */
    long create(SessionUser actor, TicketForm form, String ip);

    /**
     * The tickets the actor reported, newest first.
     *
     * @param filterOrNull only tickets in this status, or null for all of them
     */
    List<TicketSummary> listMine(SessionUser actor, TicketStatus filterOrNull);

    /**
     * One ticket for its reporter, its assigned technician or an admin. A technician
     * may also open an OPEN ticket that nobody is assigned to (the shared queue).
     *
     * @param ip the caller's address, recorded when the attempt is refused
     * @throws com.rootcause.fixdesk.common.NotFoundException  when the ticket does not exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor has no access (audited)
     */
    TicketView get(SessionUser actor, long ticketId, String ip);

    /**
     * The current values of a ticket, for its reporter to edit. Only the reporter
     * counts as the owner here: an admin or the assignee is refused.
     *
     * @throws TicketStateException when the ticket is not OPEN any more
     */
    TicketEditForm editForm(SessionUser actor, long ticketId, String ip);

    /**
     * The choices for editing: as for a new ticket, plus the ticket's own location
     * when that one has been hidden since, so saving does not force a move.
     */
    TicketFormOptions editFormOptions(SessionUser actor, long ticketId, String ip);

    /**
     * The reporter changes title, description, category or location of an OPEN
     * ticket. The two safety answers cannot be changed.
     *
     * @return true when something was changed; false when the form held what was already
     *         stored, so nothing was written or audited
     * @throws TicketStateException when the ticket is not OPEN, or stopped being OPEN while editing
     */
    boolean update(SessionUser actor, long ticketId, TicketEditForm form, String ip);

    /**
     * The reporter cancels an OPEN or IN_PROGRESS ticket and announces it with a
     * {@link TicketCancelledEvent}. Tickets are never deleted.
     *
     * @param reasonOrNull kept in the status history; blank counts as no reason
     * @throws TicketStateException when the ticket can no longer be cancelled
     */
    void cancel(SessionUser actor, long ticketId, String reasonOrNull, String ip);
}
