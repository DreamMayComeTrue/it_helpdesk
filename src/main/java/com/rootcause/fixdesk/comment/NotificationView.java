package com.rootcause.fixdesk.comment;

import java.time.LocalDateTime;

/**
 * One notification as its owner sees it. The message is a fixed sentence built
 * by NotificationMessages; never bound from a form.
 *
 * @param ticketId the ticket the message is about, or null
 */
public record NotificationView(long id, Long ticketId, String message, boolean read, LocalDateTime createdAt) {
}
