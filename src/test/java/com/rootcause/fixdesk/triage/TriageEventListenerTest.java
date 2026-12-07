package com.rootcause.fixdesk.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;

import com.rootcause.fixdesk.FixDeskApplication;
import com.rootcause.fixdesk.ticket.TicketCreatedEvent;
import com.rootcause.fixdesk.ticket.TicketUpdatedEvent;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** The two ways an assessment starts: after a ticket was saved, and in the regular sweep (AC-31). */
class TriageEventListenerTest {

    private final TriageService triageService = mock(TriageService.class);
    private final TriageEventListener listener = new TriageEventListener(triageService);
    private final TriageSweepJob sweepJob = new TriageSweepJob(triageService);

    // ---- the listener ----

    @Test
    void aNewTicketIsAssessed() {
        listener.onCreated(new TicketCreatedEvent(9, 10, false));

        verify(triageService).assess(9);
        verifyNoMoreInteractions(triageService);
    }

    @Test
    void anEditedTicketIsAssessedAgain() {
        listener.onUpdated(new TicketUpdatedEvent(9));

        verify(triageService).assess(9);
        verifyNoMoreInteractions(triageService);
    }

    @Test
    void aFailureNeverLeavesTheBackgroundThread() {
        doThrow(new IllegalStateException("database is away")).when(triageService).assess(anyLong());

        assertThatCode(() -> listener.onCreated(new TicketCreatedEvent(9, 10, true))).doesNotThrowAnyException();
        assertThatCode(() -> listener.onUpdated(new TicketUpdatedEvent(9))).doesNotThrowAnyException();
    }

    @Test
    void bothMethodsRunAfterTheCommitAndOnABackgroundThread() throws Exception {
        for (Method method : new Method[] {
                TriageEventListener.class.getMethod("onCreated", TicketCreatedEvent.class),
                TriageEventListener.class.getMethod("onUpdated", TicketUpdatedEvent.class)}) {
            TransactionalEventListener afterCommit = method.getAnnotation(TransactionalEventListener.class);
            assertThat(afterCommit).as(method.getName()).isNotNull();
            assertThat(afterCommit.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
            // Without a transaction there is no saved ticket to assess.
            assertThat(afterCommit.fallbackExecution()).isFalse();
            assertThat(method.isAnnotationPresent(Async.class)).as(method.getName() + " is @Async").isTrue();
        }
        assertThat(TriageEventListener.class.isAnnotationPresent(Component.class)).isTrue();
        assertThat(FixDeskApplication.class.isAnnotationPresent(EnableAsync.class)).isTrue();
    }

    // ---- the sweep ----

    @Test
    void theSweepAsksForThePendingTickets() {
        when(triageService.assessPending()).thenReturn(8);

        sweepJob.sweep();

        verify(triageService).assessPending();
        verifyNoMoreInteractions(triageService);
    }

    @Test
    void aFailureNeverLeavesTheSchedulerThread() {
        when(triageService.assessPending()).thenThrow(new IllegalStateException("database is away"));

        assertThatCode(sweepJob::sweep).doesNotThrowAnyException();
    }

    @Test
    void theSweepTimersHaveTheirDefaultsInTheAnnotationUnderTheNamesOfTheExampleFile() throws Exception {
        Scheduled scheduled = TriageSweepJob.class.getMethod("sweep").getAnnotation(Scheduled.class);

        assertThat(scheduled.fixedDelayString()).isEqualTo("${triage.sweep.delay-ms:60000}");
        assertThat(scheduled.initialDelayString()).isEqualTo("${triage.sweep.initial-delay-ms:20000}");
        assertThat(TriageSweepJob.class.isAnnotationPresent(Component.class)).isTrue();
        assertThat(FixDeskApplication.class.isAnnotationPresent(EnableScheduling.class)).isTrue();
    }
}
