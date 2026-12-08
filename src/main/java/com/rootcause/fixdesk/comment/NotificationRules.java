package com.rootcause.fixdesk.comment;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Who is told about what. Pure rules with no database access: each method takes
 * the people involved in a ticket and returns the ids to notify, in a fixed
 * order and each id once. The person who did the action is never notified of it.
 */
final class NotificationRules {

    private static final String OPEN = "OPEN";
    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final String RESOLVED = "RESOLVED";
    private static final String CLOSED = "CLOSED";

    private NotificationRules() {
    }

    /** A ticket was assigned: the technician who got it, and the reporter. */
    static Set<Long> assigned(long technicianId, long reporterId, long actorId) {
        return without(actorId, technicianId, reporterId);
    }

    /** True for the change that means work on the ticket has started: OPEN to IN_PROGRESS. */
    static boolean workStarted(String fromStatus, String toStatus) {
        return OPEN.equals(fromStatus) && IN_PROGRESS.equals(toStatus);
    }

    /**
     * A status change. Work started: the reporter and the assignee. Resolved: the reporter.
     * Closed: the reporter and the assignee. Reopened: the assignee. Anything else: nobody.
     */
    static Set<Long> statusChanged(String fromStatus, String toStatus, long reporterId, Long assigneeId,
                                   long actorId) {
        if (workStarted(fromStatus, toStatus)) {
            return without(actorId, reporterId, assigneeId);
        }
        if (IN_PROGRESS.equals(fromStatus) && RESOLVED.equals(toStatus)) {
            return without(actorId, reporterId);
        }
        if (RESOLVED.equals(fromStatus) && CLOSED.equals(toStatus)) {
            return without(actorId, reporterId, assigneeId);
        }
        if (RESOLVED.equals(fromStatus) && IN_PROGRESS.equals(toStatus)) {
            return without(actorId, assigneeId);
        }
        return new LinkedHashSet<>();
    }

    /** The reporter cancelled the ticket: the technician it was assigned to, if any. */
    static Set<Long> cancelled(Long assigneeId, long actorId) {
        return without(actorId, assigneeId);
    }

    /** A new comment: the reporter and the assignee. */
    static Set<Long> commented(long reporterId, Long assigneeId, long actorId) {
        return without(actorId, reporterId, assigneeId);
    }

    /** The ids in the order given, without nulls, without repeats and without the actor. */
    private static Set<Long> without(long actorId, Long... ids) {
        Set<Long> recipients = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null && id != actorId) {
                recipients.add(id);
            }
        }
        return recipients;
    }
}
