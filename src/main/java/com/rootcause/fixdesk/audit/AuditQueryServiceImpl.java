package com.rootcause.fixdesk.audit;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Service;

/**
 * RoleGuard keeps everybody but admins off /audit; the role is checked here
 * again, and somebody who gets this far past the first lock is recorded. The
 * pages only read, so opening one writes nothing: an audit row for every view
 * would fill the log with its own readers.
 */
@Service
public class AuditQueryServiceImpl implements AuditQueryService {

    /** How many choices the actor filter and the action filter list. */
    static final int ACTORS_LIMIT = 500;
    static final int ACTIONS_LIMIT = 200;
    /** How many audit rows the history of one ticket shows. */
    static final int TICKET_AUDIT_LIMIT = 500;
    /** How many decisions, escalations and proposed actions the history of one ticket shows, each. */
    static final int TICKET_LIST_LIMIT = 200;

    /** Audit detail of a refused attempt. Fixed codes, never text. */
    static final String DENIED_SEARCH = "audit search";
    static final String DENIED_TICKET = "audit ticket";

    private final AuditQueryDao dao;
    private final AuditService auditService;
    private final Clock clock;

    public AuditQueryServiceImpl(AuditQueryDao dao, AuditService auditService, Clock clock) {
        this.dao = dao;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    public AuditSearchView search(SessionUser actor, AuditSearchForm form, String ip) {
        requireAdmin(actor, DENIED_SEARCH, ip);
        AuditFilter filter = AuditFilter.parse(form, LocalDate.now(clock));

        // One row more than a page holds: when it comes back, an older page follows.
        int size = filter.size();
        List<AuditRow> rows = dao.search(filter, size + 1, (filter.page() - 1) * size);
        boolean hasNext = rows.size() > size;
        if (hasNext) {
            rows = List.copyOf(rows.subList(0, size));
        }
        return new AuditSearchView(filter, rows, hasNext, dao.actors(ACTORS_LIMIT), dao.actions(ACTIONS_LIMIT),
                AuditFilter.ENTITY_TYPES);
    }

    @Override
    public TicketHistoryView ticketHistory(SessionUser actor, long ticketId, String ip) {
        // Before the ticket is read: a refused person learns nothing about it.
        requireAdmin(actor, DENIED_TICKET, ip);
        TicketHeader ticket = dao.ticket(ticketId).orElseThrow(() -> new NotFoundException("Ticket not found"));
        return new TicketHistoryView(ticket,
                dao.forTicket(ticketId, TICKET_AUDIT_LIMIT),
                dao.decisions(ticketId, TICKET_LIST_LIMIT),
                dao.escalations(ticketId, TICKET_LIST_LIMIT),
                dao.aiActions(ticketId, TICKET_LIST_LIMIT));
    }

    /** The second lock behind RoleGuard. A refused attempt is recorded with a fixed code and nothing else. */
    private void requireAdmin(SessionUser actor, String attempt, String ip) {
        if (actor == null) {
            throw new ForbiddenException("Only admins read the audit log");
        }
        if (!actor.isAdmin()) {
            auditService.log(actor.id(), "ACCESS_DENIED", null, null, attempt, ip);
            throw new ForbiddenException("Only admins read the audit log");
        }
    }
}
