package com.rootcause.fixdesk.workflow;

import com.rootcause.fixdesk.ticket.TicketCancelledEvent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * What Module 4 does when another module changes a ticket. Module 2 cancels a
 * ticket and publishes an event; after that transaction has committed, the
 * technician who was working on the ticket is freed here.
 */
@Component
public class WorkflowEventListener {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEventListener.class);

    private final StatusService statusService;

    public WorkflowEventListener(StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * Runs only after the cancel is committed, so a cancel that was rolled back frees
     * nobody. The cancel itself is done by then: a failure here is logged and must not
     * reach the reporter as an error page.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCancelled(TicketCancelledEvent event) {
        try {
            statusService.releaseAfterCancel(event.ticketId(), event.fromStatus(), event.assigneeId());
        } catch (RuntimeException e) {
            // Ids only: no ticket text and no exception message, which could carry SQL or data.
            log.error("Duty status not released after the cancel of ticket {} ({})", event.ticketId(),
                    e.getClass().getSimpleName());
        }
    }
}
