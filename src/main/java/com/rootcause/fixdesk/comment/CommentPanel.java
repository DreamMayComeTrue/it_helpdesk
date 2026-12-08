package com.rootcause.fixdesk.comment;

import java.util.List;

/**
 * Module 5's part of the ticket page: the thread, oldest comment first, and
 * whether this viewer may add to it. Built by CommentService after its own
 * access check.
 *
 * @param notAllowedReason null when {@code canPost} is true; otherwise {@link #CLOSED}
 *                         or {@link #NOT_YOURS}. The template shows a fixed sentence for each.
 */
public record CommentPanel(long ticketId, List<CommentView> comments, boolean canPost, String notAllowedReason) {

    /** The ticket is CLOSED or CANCELLED. */
    public static final String CLOSED = "closed";
    /** The viewer may read the ticket but is not its reporter, its assignee or an admin. */
    public static final String NOT_YOURS = "not yours";
}
