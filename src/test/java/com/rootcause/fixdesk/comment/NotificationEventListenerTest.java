package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.lang.reflect.Method;
import java.util.Arrays;

import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.triage.TicketAssignedEvent;
import com.rootcause.fixdesk.triage.TicketUrgencyRaisedEvent;
import com.rootcause.fixdesk.workflow.TicketStatusChangedEvent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** The listener that connects Module 5 to the events of the other modules. */
class NotificationEventListenerTest {

    private static final TicketStatusChangedEvent STARTED = new TicketStatusChangedEvent(7, "OPEN", "IN_PROGRESS",
            20);
    private static final TicketAssignedEvent ASSIGNED = new TicketAssignedEvent(7, 20, 1);
    private static final TicketCancelledEvent CANCELLED = new TicketCancelledEvent(7, 10, "IN_PROGRESS", 20L);
    private static final TicketUrgencyRaisedEvent RAISED = new TicketUrgencyRaisedEvent(7, "LIFE_SAFETY", false);

    private final NotificationService notificationService = mock(NotificationService.class);
    private final EscalationService escalationService = mock(EscalationService.class);
    private final NotificationEventListener listener = new NotificationEventListener(notificationService,
            escalationService);

    private static Method method(String name) {
        return Arrays.stream(NotificationEventListener.class.getMethods())
                .filter(candidate -> candidate.getName().equals(name)).findFirst().orElseThrow();
    }

    // ---- each event goes to its own service method ----

    @Test
    void aStatusChangeGoesToTheNotificationService() {
        listener.onStatusChanged(STARTED);

        verify(notificationService).notifyStatusChanged(STARTED);
        verifyNoMoreInteractions(notificationService);
        verifyNoInteractions(escalationService);
    }

    @Test
    void anAssignmentGoesToTheNotificationService() {
        listener.onAssigned(ASSIGNED);

        verify(notificationService).notifyAssigned(ASSIGNED);
        verifyNoMoreInteractions(notificationService);
        verifyNoInteractions(escalationService);
    }

    @Test
    void aCancelGoesToTheNotificationService() {
        listener.onCancelled(CANCELLED);

        verify(notificationService).notifyCancelled(CANCELLED);
        verifyNoMoreInteractions(notificationService);
        verifyNoInteractions(escalationService);
    }

    @Test
    void aRaisedUrgencyStartsTheAlertWithTheIdTheLevelAndTheFlagOfTheEvent() {
        listener.onUrgencyRaised(RAISED);
        listener.onUrgencyRaised(new TicketUrgencyRaisedEvent(6, "ACCESS_CRITICAL", true));

        verify(escalationService).start(7, "LIFE_SAFETY", false);
        verify(escalationService).start(6, "ACCESS_CRITICAL", true);
        verifyNoMoreInteractions(escalationService);
        verifyNoInteractions(notificationService);
    }

    // ---- a failure never reaches whoever made the change ----

    @Test
    void aFailureAfterTheCommitNeverLeavesTheListener() {
        // The change is committed by now: the person must get their page, not an error page.
        doThrow(new IllegalStateException("database is away")).when(notificationService).notifyStatusChanged(any());
        doThrow(new IllegalStateException("database is away")).when(notificationService).notifyAssigned(any());
        doThrow(new IllegalStateException("database is away")).when(notificationService).notifyCancelled(any());

        assertThatCode(() -> listener.onStatusChanged(STARTED)).doesNotThrowAnyException();
        assertThatCode(() -> listener.onAssigned(ASSIGNED)).doesNotThrowAnyException();
        assertThatCode(() -> listener.onCancelled(CANCELLED)).doesNotThrowAnyException();
    }

    @Test
    void aFailureWhileStartingAnAlertNeverReachesTheAssessmentThatRaisedTheUrgency() {
        // The listener runs on the thread of the triage job: an exception here would stop its batch.
        doThrow(new IllegalStateException("database is away")).when(escalationService)
                .start(anyLong(), any(), anyBoolean());

        assertThatCode(() -> listener.onUrgencyRaised(RAISED)).doesNotThrowAnyException();
    }

    // ---- when the listener runs ----

    @ParameterizedTest
    @ValueSource(strings = {"onStatusChanged", "onAssigned", "onCancelled"})
    void theTicketEventsAreHandledOnlyAfterTheChangeHasCommitted(String name) {
        TransactionalEventListener annotation = method(name).getAnnotation(TransactionalEventListener.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        // An event published outside a transaction is still handled.
        assertThat(annotation.fallbackExecution()).isTrue();
    }

    @Test
    void theUrgencyEventIsPublishedOutsideATransactionSoItsListenerIsAPlainOne() {
        Method onUrgencyRaised = method("onUrgencyRaised");

        assertThat(onUrgencyRaised.getAnnotation(EventListener.class)).isNotNull();
        // A transactional listener without a transaction would never be called.
        assertThat(onUrgencyRaised.getAnnotation(TransactionalEventListener.class)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"onStatusChanged", "onAssigned", "onCancelled", "onUrgencyRaised"})
    void noListenerRunsOnABackgroundThread(String name) {
        // The notification is there when the next page loads, and nothing is scheduled.
        assertThat(method(name).getAnnotation(Async.class)).isNull();
    }

    @Test
    void theListenerIsABean() {
        assertThat(NotificationEventListener.class.isAnnotationPresent(Component.class)).isTrue();
    }
}
