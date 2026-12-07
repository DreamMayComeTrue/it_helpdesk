package com.rootcause.fixdesk.workflow;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketStatus;

import org.springframework.stereotype.Component;

/**
 * Who may work on a ticket (start it, resolve it, group it into an incident).
 * An admin may work on any ticket. A technician may work on a ticket assigned to
 * them, and on an OPEN ticket that nobody is assigned to. A user never works on
 * a ticket. Seeing a ticket is a separate rule: OwnershipChecker.canViewTicket.
 */
@Component
public class WorkRules {

    public boolean canWork(SessionUser actor, Ticket ticket) {
        return ticket != null && canWork(actor, ticket.assigneeId(), ticket.status());
    }

    /** The same rule for a row that carries only the assignee and the status. */
    public boolean canWork(SessionUser actor, Long assigneeId, String status) {
        if (actor == null) {
            return false;
        }
        if (actor.isAdmin()) {
            return true;
        }
        if (!actor.isTechnician()) {
            return false;
        }
        if (assigneeId != null) {
            return assigneeId == actor.id();
        }
        return TicketStatus.OPEN.name().equals(status);
    }
}
