package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.ticket.TicketPagePanel;

import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** The two small classes that connect Module 4 to the ticket module: the cancel listener and the page panel. */
class WorkflowEventListenerTest {

    private final StatusService statusService = mock(StatusService.class);
    private final WorkflowEventListener listener = new WorkflowEventListener(statusService);

    @Test
    void aCancelHandsTheTicketTheOldStatusAndTheAssigneeToTheStatusService() {
        listener.onCancelled(new TicketCancelledEvent(7, 10, "IN_PROGRESS", 20L));

        verify(statusService).releaseAfterCancel(7, "IN_PROGRESS", 20L);
        verifyNoMoreInteractions(statusService);
    }

    @Test
    void aCancelOfAnUnassignedTicketPassesNoAssignee() {
        listener.onCancelled(new TicketCancelledEvent(7, 10, "OPEN", null));

        verify(statusService).releaseAfterCancel(7, "OPEN", null);
    }

    @Test
    void aFailureAfterTheCancelNeverReachesTheReporter() {
        // The cancel is committed by now: the reporter must get the ticket page, not an error page.
        doThrow(new IllegalStateException("database is away"))
                .when(statusService).releaseAfterCancel(anyLong(), any(), any());

        assertThatCode(() -> listener.onCancelled(new TicketCancelledEvent(7, 10, "IN_PROGRESS", 20L)))
                .doesNotThrowAnyException();
    }

    @Test
    void theListenerRunsOnlyAfterTheCancelHasCommitted() throws Exception {
        TransactionalEventListener annotation = WorkflowEventListener.class
                .getMethod("onCancelled", TicketCancelledEvent.class)
                .getAnnotation(TransactionalEventListener.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        assertThat(WorkflowEventListener.class.isAnnotationPresent(Component.class)).isTrue();
    }

    // ---- WorkflowTicketPanel ----

    @Test
    void thePanelAsksTheStatusServiceForThisViewerAndAddsThreeEmptyForms() {
        SessionUser viewer = new SessionUser(20, "Farid", Role.TECHNICIAN);
        TicketWorkflowView view = new TicketWorkflowView(7, "OPEN", true, false, false, false, false, false, null,
                null, null, List.of(), null);
        when(statusService.panel(viewer, 7, "10.0.0.1")).thenReturn(view);

        Map<String, Object> attributes = new WorkflowTicketPanel(statusService).attributes(viewer, 7, "10.0.0.1");

        assertThat(attributes).containsOnlyKeys("workflowPanel", "statusForm", "reopenForm", "rateForm");
        assertThat(attributes.get("workflowPanel")).isSameAs(view);
        assertThat(attributes.get("statusForm")).isInstanceOf(StatusForm.class);
        assertThat(attributes.get("reopenForm")).isInstanceOf(ReopenForm.class);
        assertThat(attributes.get("rateForm")).isInstanceOf(RateForm.class);
        assertThat(((StatusForm) attributes.get("statusForm")).getNote()).isNull();
    }

    @Test
    void thePanelIsABeanTheTicketPageFindsThroughItsInterface() {
        assertThat(TicketPagePanel.class).isAssignableFrom(WorkflowTicketPanel.class);
        assertThat(WorkflowTicketPanel.class.isAnnotationPresent(Component.class)).isTrue();
    }
}
