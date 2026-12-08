package com.rootcause.fixdesk.comment;

/**
 * The result of an acknowledgement.
 *
 * @param ticketId the ticket the alert was about
 * @param rows     how many waiting rows of that ticket were acknowledged now; 0 means
 *                 somebody had acknowledged the alert already
 */
public record AlertAck(long ticketId, int rows) {

    public boolean acknowledgedNow() {
        return rows > 0;
    }
}
