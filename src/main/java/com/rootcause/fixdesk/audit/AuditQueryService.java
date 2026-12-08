package com.rootcause.fixdesk.audit;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * The audit pages (Module 8), for admins only. Both methods only read. Opening a
 * page is not recorded; an attempt by somebody who is not an admin is.
 */
public interface AuditQueryService {

    /**
     * One page of the audit log, newest first.
     *
     * @param form the filters as they arrived; a value that is not valid is replaced by its default
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not an admin (audited)
     */
    AuditSearchView search(SessionUser actor, AuditSearchForm form, String ip);

    /**
     * The audit history of one ticket.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not an admin (audited)
     * @throws com.rootcause.fixdesk.common.NotFoundException  when there is no such ticket
     */
    TicketHistoryView ticketHistory(SessionUser actor, long ticketId, String ip);
}
