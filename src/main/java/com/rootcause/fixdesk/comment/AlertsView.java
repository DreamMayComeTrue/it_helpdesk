package com.rootcause.fixdesk.comment;

import java.util.List;

/**
 * The alerts page: the alerts that still wait for somebody to acknowledge them,
 * oldest first, and the other recent ones, newest first.
 *
 * @param moreWaiting how many waiting alerts are not in {@code waiting} because the
 *                    list is cut at its limit; 0 when all of them are shown
 */
public record AlertsView(List<AlertRow> waiting, List<AlertRow> recent, long moreWaiting) {

    /** A page that shows every waiting alert. */
    public AlertsView(List<AlertRow> waiting, List<AlertRow> recent) {
        this(waiting, recent, 0);
    }

    public boolean empty() {
        return waiting.isEmpty() && recent.isEmpty();
    }
}
