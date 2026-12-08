package com.rootcause.fixdesk.comment;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.triage.TicketAssignedEvent;
import com.rootcause.fixdesk.workflow.TicketStatusChangedEvent;

/**
 * In-app notifications (Module 5). A notification belongs to exactly one person:
 * every read and every change is limited to the rows of the session user. The
 * text of a notification is a fixed sentence and never holds ticket or comment text.
 */
public interface NotificationService {

    /** The newest 50 notifications of this person, newest first. */
    List<NotificationView> listMine(SessionUser me);

    /** The bell count and, for staff, the number of tickets with a waiting alert. One query. */
    LayoutBadge badge(SessionUser me);

    /**
     * Marks one of this person's notifications as read.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException when the id is unknown or belongs to
     *                                                        somebody else; audited as NOTIFICATION_READ_REFUSED
     */
    void markRead(SessionUser me, long notificationId, String ip);

    /** Marks all of this person's unread notifications as read and returns how many there were. */
    int markAllRead(SessionUser me, String ip);

    /** Tells the reporter and the assignee about a new comment. Joins the transaction of the comment. */
    void notifyComment(Ticket ticket, SessionUser author);

    /** Called after the status change has committed; runs in its own transaction. */
    void notifyStatusChanged(TicketStatusChangedEvent event);

    /** Called after the assignment has committed; runs in its own transaction. */
    void notifyAssigned(TicketAssignedEvent event);

    /** Called after the cancel has committed; runs in its own transaction. */
    void notifyCancelled(TicketCancelledEvent event);
}
