package com.rootcause.fixdesk.workflow;

import java.util.List;

/**
 * Reads ticket_status_history for the timeline on the ticket page. The table is
 * append-only: rows are written with TicketDao.insertStatusHistory and nothing
 * ever changes or removes one.
 */
public interface StatusHistoryDao {

    /** The status changes of one ticket, oldest first, each with the name of who made it. */
    List<StatusHistoryEntry> findByTicket(long ticketId);
}
