package com.rootcause.fixdesk.workflow;

/**
 * The status changes of a ticket (Module 4). Every UPDATE names the status the
 * ticket must still have, and the person it must still belong to, in its WHERE
 * clause, so of two requests at the same moment only one changes the row.
 * Each method returns the number of rows matched: 0 means the ticket changed
 * in the meantime and nothing was written.
 */
public interface StatusDao {

    /** OPEN to IN_PROGRESS by a technician, who becomes the assignee unless they already are. */
    int startAsTechnician(long ticketId, long technicianId);

    /** OPEN to IN_PROGRESS by an admin. An existing assignee is kept; otherwise the admin becomes the assignee. */
    int startAsAdmin(long ticketId, long adminId);

    /** IN_PROGRESS to RESOLVED by the assigned technician, with the resolution note. */
    int resolveAsAssignee(long ticketId, long technicianId, String note);

    /** IN_PROGRESS to RESOLVED by an admin, whoever the assignee is. */
    int resolveAsAdmin(long ticketId, String note);

    /** RESOLVED to CLOSED by an admin; sets closed_at. */
    int closeAsAdmin(long ticketId);

    /** RESOLVED to CLOSED by the reporter, who confirms the fix; sets closed_at. */
    int confirmByOwner(long ticketId, long reporterId);

    /** RESOLVED back to IN_PROGRESS by the reporter. The assignee stays. */
    int reopenByOwner(long ticketId, long reporterId);

    /** The reporter's rating of a CLOSED ticket. Matches only while the ticket has no rating yet. */
    int rateByOwner(long ticketId, long reporterId, int rating, String commentOrNull);

    /**
     * How many tickets this person is working on right now. A locking read: it counts
     * what is committed at this moment, not what the transaction saw when it began, so a
     * ticket somebody started in between is counted. Call it inside a transaction, after
     * the row of this person was locked.
     */
    int countInProgressByAssignee(long assigneeId);

    /** The comment that came with the rating, or null when there is none. */
    String findRatingComment(long ticketId);
}
