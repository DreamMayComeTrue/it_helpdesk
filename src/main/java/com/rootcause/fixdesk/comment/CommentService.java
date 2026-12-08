package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.security.SessionUser;

/** The comment thread of a ticket (Module 5). Every method checks access to the ticket itself. */
public interface CommentService {

    /**
     * The thread for the ticket page, for anyone who may open the ticket.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException  when the ticket does not exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the viewer may not open the ticket;
     *                                                         audited as TICKET_ACCESS_DENIED "comments"
     */
    CommentPanel panel(SessionUser viewer, long ticketId, String ip);

    /**
     * The checks of {@link #add} that do not depend on the text, without writing a comment:
     * the ticket exists, the actor is its reporter, its assigned technician or an admin, and
     * it still takes comments. For a post whose text is not valid, so that somebody with no
     * right to comment gets the same answer whatever they typed.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException  when the ticket does not exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is none of the three;
     *                                                         audited as TICKET_ACCESS_DENIED "comment"
     * @throws CommentRefusedException                         when the ticket is CLOSED or CANCELLED
     */
    void requireMayComment(SessionUser actor, long ticketId, String ip);

    /**
     * Adds a comment as the reporter, the assigned technician or an admin. Two posts of one
     * person at the same moment are handled one after the other. Each attempt is a transaction
     * of its own: one that loses a deadlock is rolled back as a whole and made once more, and
     * when that fails too the failure of the database leaves this method. A refusal is never
     * tried again.
     *
     * @return the id of the new comment
     * @throws com.rootcause.fixdesk.common.NotFoundException  when the ticket does not exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is none of the three;
     *                                                         audited as TICKET_ACCESS_DENIED "comment"
     * @throws CommentRefusedException                         when the ticket is CLOSED or CANCELLED, or the
     *                                                         actor has posted too many comments in the last minute
     * @throws IllegalArgumentException                        when the text holds nothing visible or is longer
     *                                                         than 2000 characters
     */
    long add(SessionUser actor, long ticketId, String body, String ip);
}
