package com.rootcause.fixdesk.comment;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.triage.TicketAssignedEvent;
import com.rootcause.fixdesk.workflow.TicketStatusChangedEvent;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person only ever reads and changes their own notifications: the session
 * user's id goes into every statement. Who is told about a ticket change is
 * decided by NotificationRules, and the text comes from NotificationMessages.
 * The notifications written for a change are not audited one by one; the change
 * that caused them is.
 */
@Service
public class NotificationServiceImpl implements NotificationService {

    /** How many of the newest notifications the page lists. */
    static final int LIST_LIMIT = 50;

    private final NotificationDao notificationDao;
    private final TicketDao ticketDao;
    private final AuditService auditService;

    public NotificationServiceImpl(NotificationDao notificationDao, TicketDao ticketDao,
                                   AuditService auditService) {
        this.notificationDao = notificationDao;
        this.ticketDao = ticketDao;
        this.auditService = auditService;
    }

    // ---- the owner's own rows ----

    @Override
    public List<NotificationView> listMine(SessionUser me) {
        return notificationDao.findByUser(me.id(), LIST_LIMIT);
    }

    @Override
    public LayoutBadge badge(SessionUser me) {
        if (me.isStaff()) {
            return notificationDao.badgeForStaff(me.id());
        }
        // A user never sees the alert banner, so the alerts are not counted for them.
        return new LayoutBadge(notificationDao.countUnread(me.id()), 0);
    }

    // The refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = NotFoundException.class)
    public void markRead(SessionUser me, long notificationId, String ip) {
        if (notificationDao.markRead(notificationId, me.id()) == 0) {
            // Unknown, or somebody else's: the same answer for both, so an id tells nothing.
            auditService.log(me.id(), "NOTIFICATION_READ_REFUSED", "NOTIFICATION", notificationId, null, ip);
            throw new NotFoundException("Notification not found");
        }
        auditService.log(me.id(), "NOTIFICATION_READ", "NOTIFICATION", notificationId, null, ip);
    }

    @Override
    @Transactional
    public int markAllRead(SessionUser me, String ip) {
        int count = notificationDao.markAllRead(me.id());
        auditService.log(me.id(), "NOTIFICATIONS_READ_ALL", "USER", me.id(), "count=" + count, ip);
        return count;
    }

    // ---- written by the system ----

    // Joins the transaction of the comment: both are saved or neither is.
    @Override
    @Transactional
    public void notifyComment(Ticket ticket, SessionUser author) {
        String message = NotificationMessages.commented(author.name(), ticket.id());
        send(NotificationRules.commented(ticket.reporterId(), ticket.assigneeId(), author.id()), ticket.id(),
                message);
    }

    // Called after the change has committed, so it cannot join that transaction: it opens its own.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyStatusChanged(TicketStatusChangedEvent event) {
        Optional<Ticket> found = ticketDao.findById(event.ticketId());
        if (found.isEmpty()) {
            return;
        }
        Ticket ticket = found.get();
        if (NotificationRules.workStarted(event.fromStatus(), event.toStatus())
                && !TicketStatus.IN_PROGRESS.name().equals(ticket.status())) {
            // The ticket has moved on in the same transaction: an incident that was resolved started
            // and resolved it at once. "Work has started" would arrive for a ticket that is resolved
            // already; the event of that later change tells the reporter, once.
            return;
        }
        String message = NotificationMessages.statusChanged(event.fromStatus(), event.toStatus(), ticket.id(),
                event.actorId() == ticket.reporterId());
        if (message == null) {
            return;
        }
        send(NotificationRules.statusChanged(event.fromStatus(), event.toStatus(), ticket.reporterId(),
                ticket.assigneeId(), event.actorId()), ticket.id(), message);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyAssigned(TicketAssignedEvent event) {
        Optional<Ticket> found = ticketDao.findById(event.ticketId());
        if (found.isEmpty()) {
            return;
        }
        Ticket ticket = found.get();
        for (long recipient : NotificationRules.assigned(event.technicianId(), ticket.reporterId(),
                event.actorId())) {
            notificationDao.insert(recipient, ticket.id(), recipient == event.technicianId()
                    ? NotificationMessages.assignedToYou(ticket.id())
                    : NotificationMessages.assignedToTechnician(ticket.id()));
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyCancelled(TicketCancelledEvent event) {
        // Only the reporter cancels a ticket, so the reporter is the actor.
        send(NotificationRules.cancelled(event.assigneeId(), event.reporterId()), event.ticketId(),
                NotificationMessages.cancelled(event.ticketId()));
    }

    private void send(Set<Long> recipients, long ticketId, String message) {
        for (long recipient : recipients) {
            notificationDao.insert(recipient, ticketId, message);
        }
    }
}
