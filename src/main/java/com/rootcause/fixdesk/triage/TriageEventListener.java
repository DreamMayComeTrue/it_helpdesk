package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.ticket.TicketCreatedEvent;
import com.rootcause.fixdesk.ticket.TicketUpdatedEvent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Starts the assessment of a ticket that was just reported or edited. It runs
 * only after Module 2's transaction has committed, so the ticket row is there to
 * read, and on a background thread, so the reporter's page never waits for it.
 * A ticket whose event is lost (the application stopped in between) is picked up
 * by TriageSweepJob.
 */
@Component
public class TriageEventListener {

    private static final Logger log = LoggerFactory.getLogger(TriageEventListener.class);

    private final TriageService triageService;

    public TriageEventListener(TriageService triageService) {
        this.triageService = triageService;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCreated(TicketCreatedEvent event) {
        assess(event.ticketId());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUpdated(TicketUpdatedEvent event) {
        assess(event.ticketId());
    }

    /** Nothing may leave the background thread as an exception. */
    private void assess(long ticketId) {
        try {
            triageService.assess(ticketId);
        } catch (RuntimeException e) {
            log.error("Assessment of ticket {} could not be started ({})", ticketId, e.getClass().getSimpleName());
        }
    }
}
