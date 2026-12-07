package com.rootcause.fixdesk.ticket;

import java.util.Map;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * A part of the ticket page that another module supplies (status actions and the
 * timeline, the assessment card, later the comment thread). The ticket page asks
 * every panel for its model attributes and includes a panel's fragment only when
 * its attribute is present, so this package never imports the other modules.
 *
 * <p>{@link #attributes} is called only after {@link TicketService#get} has allowed
 * the viewer. An implementation must still check access again in its own service,
 * and returns an empty map when it has nothing for this viewer.
 */
public interface TicketPagePanel {

    /**
     * @param ip the caller's address, recorded when the panel's service refuses the viewer
     * @return the model attributes of this panel; never null
     */
    Map<String, Object> attributes(SessionUser viewer, long ticketId, String ip);
}
