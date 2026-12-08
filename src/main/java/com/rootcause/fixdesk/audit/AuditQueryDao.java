package com.rootcause.fixdesk.audit;

import java.util.List;
import java.util.Optional;

/**
 * Reads for the audit pages. Nothing here writes: the audit log is written
 * through {@link AuditDao} only, and its rows are never changed or removed.
 * Every list has a limit.
 */
public interface AuditQueryDao {

    /** Rows inside the date range of the filter that match its other values, newest first. */
    List<AuditRow> search(AuditFilter f, int limit, int offset);

    /** Every user by name, for the actor filter. */
    List<ActorOption> actors(int limit);

    /** The action names that are in the log, in alphabetical order. */
    List<String> actions(int limit);

    Optional<TicketHeader> ticket(long ticketId);

    /** The audit rows about one ticket, oldest first. */
    List<AuditRow> forTicket(long ticketId, int limit);

    /** The priority decisions of one ticket, oldest first. */
    List<DecisionRow> decisions(long ticketId, int limit);

    /** The escalations of one ticket, oldest first. */
    List<EscalationRow> escalations(long ticketId, int limit);

    /** The proposed actions of one ticket, oldest first. The payload is not read. */
    List<AiActionRow> aiActions(long ticketId, int limit);
}
