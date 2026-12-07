package com.rootcause.fixdesk.ticket;

import java.util.List;
import java.util.Optional;

public interface TicketDao {

    Optional<Ticket> findById(long id);

    /** The tickets one person reported, newest first. */
    List<TicketSummary> findByReporter(long reporterId);

    /** Inserts an OPEN ticket with priority PENDING and returns the new id. */
    long insert(NewTicket ticket);

    /**
     * Appends one row to ticket_status_history.
     *
     * @param fromStatus null for a new ticket
     * @param note       null when there is nothing to say
     */
    void insertStatusHistory(long ticketId, String fromStatus, String toStatus, long changedBy, String note);

    /**
     * The reporter's edit. Changes the row only when it still belongs to
     * {@code reporterId} and is still OPEN.
     *
     * @return rows matched: 0 means the ticket is no longer open (or is not theirs)
     */
    int updateByOwnerWhileOpen(long id, long reporterId, String title, String description, long categoryId,
                               long locationId);

    /**
     * The reporter's cancel. Changes the row only when it still belongs to
     * {@code reporterId} and its status is still {@code expectedStatus}.
     *
     * @return rows matched: 0 means the status changed in the meantime
     */
    int cancelByOwner(long id, long reporterId, String expectedStatus);
}
