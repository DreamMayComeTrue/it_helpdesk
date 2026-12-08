package com.rootcause.fixdesk.comment;

/**
 * A comment that was not saved for a reason the person may be told: the ticket
 * takes no more comments, or they are posting too fast. The message is one of
 * the two fixed sentences below and is safe to show on the ticket page.
 */
public class CommentRefusedException extends RuntimeException {

    public static final String TICKET_CLOSED = "This ticket is closed, so new comments are not accepted.";
    public static final String TOO_FAST = "You are posting too fast. Wait a minute and try again.";

    public CommentRefusedException(String message) {
        super(message);
    }
}
