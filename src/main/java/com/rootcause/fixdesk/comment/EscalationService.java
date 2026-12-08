package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * Urgent alerts (Module 5). Phase 1 is the first step of the ladder only: an
 * in-app alert to the people on duty, shown to all staff until one of them
 * acknowledges it. No timer, no e-mail and no call.
 */
public interface EscalationService {

    /**
     * The system entry point, called for a TicketUrgencyRaisedEvent. Starts the alert at
     * most once for a ticket and a level, and only while the ticket is OPEN or
     * IN_PROGRESS with that level stored on it. Never throws to the caller. Each attempt
     * is a transaction of its own; one that fails for a reason that may pass (it lost a
     * deadlock, or a lock was not given in time) is made once more. When the start still
     * fails, nothing of it is kept, and it is logged and audited as ESCALATION_FAILED.
     *
     * @param level    LIFE_SAFETY or ACCESS_CRITICAL; anything else is ignored
     * @param verified false for a life-safety ticket whose text does not confirm the reporter's answer
     */
    void start(long ticketId, String level, boolean verified);

    /**
     * The alerts page, for staff: every waiting alert up to a limit of its own, oldest
     * first, and the newest of the others.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException for a USER; audited as ALERT_ACCESS_DENIED "list"
     */
    AlertsView alerts(SessionUser viewer, String ip);

    /**
     * Acknowledges the alert of the ticket that this escalation row belongs to. The first
     * acknowledgement closes every waiting row of that ticket.
     *
     * @param escalationId the id of an escalations row
     * @return the ticket and the rows acknowledged now; 0 rows means it was acknowledged already
     * @throws com.rootcause.fixdesk.common.NotFoundException  for an unknown id
     * @throws com.rootcause.fixdesk.common.ForbiddenException for a USER; audited as ALERT_ACCESS_DENIED "ack"
     */
    AlertAck acknowledge(SessionUser actor, long escalationId, String ip);
}
