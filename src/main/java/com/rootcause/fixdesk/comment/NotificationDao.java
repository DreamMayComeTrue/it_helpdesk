package com.rootcause.fixdesk.comment;

import java.util.List;

/** The notifications table. Every read and every change names the owner of the rows. */
public interface NotificationDao {

    /**
     * Adds one unread notification.
     *
     * @param ticketId the ticket the message is about, or null
     * @param message  a fixed sentence from NotificationMessages, at most 255 characters
     */
    void insert(long userId, Long ticketId, String message);

    /** The notifications of one person, newest first, at most {@code limit}. */
    List<NotificationView> findByUser(long userId, int limit);

    /**
     * Marks one notification as read, only when it belongs to {@code userId}.
     *
     * @return rows matched: 0 means there is no such notification for this person
     */
    int markRead(long id, long userId);

    /** Marks every unread notification of one person as read and returns how many there were. */
    int markAllRead(long userId);

    long countUnread(long userId);

    /**
     * For staff, in one statement: this person's unread notifications, and the number of
     * tickets that are still OPEN or IN_PROGRESS with an alert nobody has acknowledged.
     */
    LayoutBadge badgeForStaff(long userId);
}
