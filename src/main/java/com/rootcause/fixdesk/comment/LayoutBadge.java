package com.rootcause.fixdesk.comment;

/**
 * What the layout shows on every page: the number on the bell and, for staff,
 * how many tickets have an urgent alert that nobody has acknowledged.
 *
 * @param unread     the viewer's unread notifications
 * @param openAlerts tickets with a waiting alert; always 0 for a USER
 */
public record LayoutBadge(long unread, long openAlerts) {

    private static final long SHOWN_MAX = 99;

    /** The number on the bell: "99+" above 99. */
    public String unreadLabel() {
        return unread > SHOWN_MAX ? SHOWN_MAX + "+" : Long.toString(unread);
    }
}
