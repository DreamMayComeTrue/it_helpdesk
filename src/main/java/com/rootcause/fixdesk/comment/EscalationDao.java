package com.rootcause.fixdesk.comment;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * The escalations table and the two reads an alert needs from tickets and users.
 * A row is inserted once and never deleted; the only later change fills in who
 * acknowledged it, once.
 */
public interface EscalationDao {

    /**
     * Reads the ticket and locks its row until the transaction ends, so two starts
     * for the same ticket run one after the other.
     */
    Optional<TicketUrgencyState> lockTicket(long ticketId);

    /** True when an alert of this level was already started for the ticket. */
    boolean exists(long ticketId, String level);

    /**
     * The first active person of this role who is ON_DUTY, otherwise the first who is BUSY.
     *
     * @param role "TECHNICIAN" or "ADMIN", from the code only
     */
    Optional<Long> firstOnDuty(String role);

    /** Every active admin, whatever their duty status. */
    List<Long> activeAdmins();

    /**
     * Appends one step and returns its id.
     *
     * @param contactedId the person contacted, or null when there was nobody to contact
     */
    long insertStep(long ticketId, String level, int step, Long contactedId, String channel, LocalDateTime sentAt);

    Optional<EscalationRef> findById(long id);

    /**
     * Acknowledges every row of the ticket that nobody has acknowledged yet.
     *
     * @return rows changed: 0 means the alert was acknowledged already
     */
    int acknowledgeTicket(long ticketId, long userId, LocalDateTime at);

    /**
     * The rows that wait for an acknowledgement (not acknowledged, ticket OPEN or IN_PROGRESS),
     * with the names and the ticket's status and location. Oldest first, at most {@code limit}.
     */
    List<AlertRow> waiting(int limit);

    /** How many rows wait for an acknowledgement in all, however many {@link #waiting} returned. */
    long countWaiting();

    /**
     * The newest rows that do not wait any more (acknowledged, or the ticket is no longer OPEN
     * or IN_PROGRESS), with the names and the ticket's status and location, at most {@code limit}.
     */
    List<AlertRow> recent(int limit);
}
