package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.triage.TicketAssignedEvent;
import com.rootcause.fixdesk.triage.TicketUrgencyRaisedEvent;
import com.rootcause.fixdesk.workflow.TicketStatusChangedEvent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * What Module 5 does when another module changes a ticket. The other modules
 * publish events that carry ids and codes only. The people involved are notified
 * here after that change has committed, so a change that was rolled back notifies
 * nobody, and a raised urgency starts its alert. The change itself is done by
 * then: a failure here is logged and must never reach the person, or the triage
 * job, as an error.
 */
@Component
public class NotificationEventListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationEventListener.class);

    private final NotificationService notificationService;
    private final EscalationService escalationService;

    public NotificationEventListener(NotificationService notificationService, EscalationService escalationService) {
        this.notificationService = notificationService;
        this.escalationService = escalationService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStatusChanged(TicketStatusChangedEvent event) {
        try {
            notificationService.notifyStatusChanged(event);
        } catch (RuntimeException e) {
            // Ids only: no ticket text and no exception message, which could carry SQL or data.
            log.error("No notification for the status change of ticket {} ({})", event.ticketId(),
                    e.getClass().getSimpleName());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAssigned(TicketAssignedEvent event) {
        try {
            notificationService.notifyAssigned(event);
        } catch (RuntimeException e) {
            log.error("No notification for the assignment of ticket {} ({})", event.ticketId(),
                    e.getClass().getSimpleName());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCancelled(TicketCancelledEvent event) {
        try {
            notificationService.notifyCancelled(event);
        } catch (RuntimeException e) {
            log.error("No notification for the cancel of ticket {} ({})", event.ticketId(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * The assessment that raised the urgency has committed and the event is published
     * outside any transaction, so this is a plain listener: a transactional one would
     * never be called.
     */
    @EventListener
    public void onUrgencyRaised(TicketUrgencyRaisedEvent event) {
        try {
            escalationService.start(event.ticketId(), event.level(), event.verified());
        } catch (RuntimeException e) {
            log.error("The alert for ticket {} could not be started ({})", event.ticketId(),
                    e.getClass().getSimpleName());
        }
    }
}
