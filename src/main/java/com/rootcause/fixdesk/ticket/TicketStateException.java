package com.rootcause.fixdesk.ticket;

/**
 * An edit or cancel was refused because of the ticket's status (for example a
 * technician started work in the meantime). The message is written for the
 * reporter: the controller shows it as an error flash on the ticket page.
 */
public class TicketStateException extends RuntimeException {

    public TicketStateException(String message) {
        super(message);
    }
}
