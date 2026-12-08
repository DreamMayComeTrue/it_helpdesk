package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * One attempt to start step 1 of the escalation ladder, and the record of a start
 * that failed, with mocked DAOs and a fixed clock. The second attempt is decided
 * by EscalationServiceImpl and is tested there.
 */
class EscalationStarterImplTest {

    private static final long TICKET_ID = 7;
    private static final long FARID = 2;
    private static final long NORAINI = 1;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);

    private final EscalationDao dao = mock(EscalationDao.class);
    private final NotificationDao notifications = mock(NotificationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
    private final EscalationStarterImpl starter = new EscalationStarterImpl(dao, notifications, audit, clock);

    // ---- fixtures ----

    private void stored(String status, String urgencyLevel) {
        when(dao.lockTicket(TICKET_ID)).thenReturn(Optional.of(
                new TicketUrgencyState(TICKET_ID, status, urgencyLevel)));
    }

    private void onDuty(String role, Long userId) {
        when(dao.firstOnDuty(role)).thenReturn(Optional.ofNullable(userId));
    }

    private void nothingWasStarted() {
        verify(dao, never()).insertStep(anyLong(), any(), anyInt(), any(), any(), any());
        verifyNoInteractions(notifications);
        verifyNoInteractions(audit);
    }

    // ---- who is contacted ----

    @Test
    void aLifeSafetyTicketAlertsTheFirstTechnicianOnDutyAndNobodyElse() {
        stored("OPEN", "LIFE_SAFETY");
        onDuty("TECHNICIAN", FARID);

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, FARID, "IN_APP", NOW);
        verify(notifications).insert(FARID, TICKET_ID, "Urgent: ticket #7 needs attention now (life safety).");
        verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=1", null);
        // Technician first: the admin is not looked for.
        verify(dao, never()).firstOnDuty("ADMIN");
        verify(dao, never()).activeAdmins();
        verifyNoMoreInteractions(notifications);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anUnverifiedLifeSafetyTicketSaysSoInTheNotificationAndTheAudit() {
        stored("OPEN", "LIFE_SAFETY");
        onDuty("TECHNICIAN", FARID);

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", false);

        verify(notifications).insert(FARID, TICKET_ID,
                "Urgent: ticket #7 needs attention now (life safety, not yet verified).");
        verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY verified=false step=1 channel=IN_APP contacts=1", null);
    }

    @Test
    void anAccessCriticalTicketAlertsTheTechnicianAndTheAdminOnDuty() {
        stored("OPEN", "ACCESS_CRITICAL");
        onDuty("TECHNICIAN", FARID);
        onDuty("ADMIN", NORAINI);

        starter.startFirstStep(TICKET_ID, "ACCESS_CRITICAL", true);

        InOrder order = inOrder(dao, notifications, audit);
        order.verify(dao).insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, FARID, "IN_APP", NOW);
        order.verify(notifications).insert(FARID, TICKET_ID,
                "Urgent: ticket #7 needs attention now (access critical).");
        order.verify(dao).insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, NORAINI, "IN_APP", NOW);
        order.verify(notifications).insert(NORAINI, TICKET_ID,
                "Urgent: ticket #7 needs attention now (access critical).");
        order.verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=ACCESS_CRITICAL verified=true step=1 channel=IN_APP contacts=2", null);
        verify(dao, never()).activeAdmins();
        verifyNoMoreInteractions(notifications);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anAccessCriticalTicketWithOnlyAnAdminOnDutyAlertsThatAdmin() {
        stored("OPEN", "ACCESS_CRITICAL");
        onDuty("TECHNICIAN", null);
        onDuty("ADMIN", NORAINI);

        starter.startFirstStep(TICKET_ID, "ACCESS_CRITICAL", true);

        verify(dao).insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, NORAINI, "IN_APP", NOW);
        verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=ACCESS_CRITICAL verified=true step=1 channel=IN_APP contacts=1", null);
        // Somebody on duty was found: this is not the nobody-on-duty case.
        verify(dao, never()).activeAdmins();
        verifyNoMoreInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIFE_SAFETY", "ACCESS_CRITICAL"})
    void withNobodyOnDutyEveryActiveAdminIsAlertedAndThatIsAudited(String level) {
        stored("OPEN", level);
        onDuty("TECHNICIAN", null);
        onDuty("ADMIN", null);
        when(dao.activeAdmins()).thenReturn(List.of(NORAINI, 9L));

        starter.startFirstStep(TICKET_ID, level, true);

        verify(dao).insertStep(TICKET_ID, level, 1, NORAINI, "IN_APP", NOW);
        verify(dao).insertStep(TICKET_ID, level, 1, 9L, "IN_APP", NOW);
        verify(notifications).insert(eq(NORAINI), eq(TICKET_ID), anyString());
        verify(notifications).insert(eq(9L), eq(TICKET_ID), anyString());
        InOrder order = inOrder(audit);
        order.verify(audit).log(null, "ESCALATION_NO_STAFF_ON_DUTY", "TICKET", TICKET_ID,
                "level=" + level + " admins=2", null);
        order.verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=" + level + " verified=true step=1 channel=IN_APP contacts=2", null);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void withNoActiveAdminEitherTheAlertIsStillRecordedSoTheBannerShows() {
        stored("OPEN", "LIFE_SAFETY");
        onDuty("TECHNICIAN", null);
        when(dao.activeAdmins()).thenReturn(List.of());

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        // One row with nobody contacted; a life-safety report is never silently dropped.
        verify(dao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, null, "IN_APP", NOW);
        verifyNoInteractions(notifications);
        verify(audit).log(null, "ESCALATION_NO_STAFF_ON_DUTY", "TICKET", TICKET_ID, "level=LIFE_SAFETY admins=0",
                null);
        verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=0", null);
    }

    @Test
    void aTicketInProgressIsStillAlerted() {
        stored("IN_PROGRESS", "LIFE_SAFETY");
        onDuty("TECHNICIAN", FARID);

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, FARID, "IN_APP", NOW);
    }

    @Test
    void theRoleAskedForIsOnlyEverOneOfTheTwoCodeConstants() {
        stored("OPEN", "ACCESS_CRITICAL");
        onDuty("TECHNICIAN", FARID);
        onDuty("ADMIN", NORAINI);

        starter.startFirstStep(TICKET_ID, "ACCESS_CRITICAL", true);

        ArgumentCaptor<String> roles = ArgumentCaptor.forClass(String.class);
        verify(dao, times(2)).firstOnDuty(roles.capture());
        assertThat(roles.getAllValues()).containsExactly("TECHNICIAN", "ADMIN");
    }

    // ---- once only, and only for what the database says ----

    @Test
    void secondStartIsNoop() {
        stored("OPEN", "LIFE_SAFETY");
        when(dao.exists(TICKET_ID, "LIFE_SAFETY")).thenReturn(true);

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao, never()).firstOnDuty(any());
        nothingWasStarted();
    }

    @Test
    void theTicketRowIsLockedBeforeAnythingIsCheckedOrWritten() {
        stored("OPEN", "LIFE_SAFETY");
        onDuty("TECHNICIAN", FARID);

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        InOrder order = inOrder(dao);
        order.verify(dao).lockTicket(TICKET_ID);
        order.verify(dao).exists(TICKET_ID, "LIFE_SAFETY");
        order.verify(dao).firstOnDuty("TECHNICIAN");
        order.verify(dao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, FARID, "IN_APP", NOW);
    }

    @Test
    void anAlertOfTheOtherLevelDoesNotStopThisOne() {
        // Raised from access critical to life safety: the guard is per ticket and level.
        stored("OPEN", "LIFE_SAFETY");
        when(dao.exists(TICKET_ID, "ACCESS_CRITICAL")).thenReturn(true);
        onDuty("TECHNICIAN", FARID);

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao).exists(TICKET_ID, "LIFE_SAFETY");
        verify(dao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, FARID, "IN_APP", NOW);
    }

    @Test
    void aTicketThatDoesNotExistStartsNothing() {
        when(dao.lockTicket(TICKET_ID)).thenReturn(Optional.empty());

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao, never()).exists(anyLong(), any());
        nothingWasStarted();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED", "CANCELLED"})
    void aTicketThatIsNoLongerOpenStartsNothing(String status) {
        stored(status, "LIFE_SAFETY");

        starter.startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao, never()).exists(anyLong(), any());
        verify(dao, never()).firstOnDuty(any());
        nothingWasStarted();
    }

    @ParameterizedTest
    @CsvSource({"LIFE_SAFETY, NONE", "LIFE_SAFETY, ACCESS_CRITICAL", "ACCESS_CRITICAL, NONE",
            "ACCESS_CRITICAL, LIFE_SAFETY"})
    void anEventWhoseLevelIsNotTheOneStoredOnTheTicketStartsNothing(String eventLevel, String storedLevel) {
        // The database is trusted, not the event.
        stored("OPEN", storedLevel);

        starter.startFirstStep(TICKET_ID, eventLevel, true);

        verify(dao, never()).firstOnDuty(any());
        nothingWasStarted();
    }

    // ---- a failure leaves the attempt, so that nothing of it is kept ----

    @Test
    void aFailureLeavesTheAttemptSoItsTransactionIsRolledBackAsAWhole() {
        stored("OPEN", "ACCESS_CRITICAL");
        onDuty("TECHNICIAN", FARID);
        onDuty("ADMIN", NORAINI);
        doThrow(new CannotAcquireLockException("Deadlock found when trying to get lock"))
                .when(notifications).insert(eq(NORAINI), any(), any());

        assertThatThrownBy(() -> starter.startFirstStep(TICKET_ID, "ACCESS_CRITICAL", true))
                .isInstanceOf(CannotAcquireLockException.class);

        // The audit row of a finished start is never written; the first row goes with the rollback.
        verifyNoInteractions(audit);
    }

    @Test
    void anAttemptIsATransactionOfItsOwnThatAnyExceptionRollsBack() throws Exception {
        Transactional annotation = EscalationStarterImpl.class
                .getMethod("startFirstStep", long.class, String.class, boolean.class)
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(annotation.noRollbackFor()).isEmpty();
    }

    // ---- the record of a start that failed ----

    @ParameterizedTest
    @ValueSource(strings = {"LIFE_SAFETY", "ACCESS_CRITICAL"})
    void aFailedStartIsAuditedBySystemWithTheLevelAndTheClassOfTheFailureOnly(String level) {
        starter.recordFailure(TICKET_ID, level, new CannotAcquireLockException(
                "PreparedStatementCallback; SQL [INSERT INTO escalations ...]; Deadlock found; secret text"));

        // No actor, no address, and no message: that could carry SQL or data.
        verify(audit).log(null, "ESCALATION_FAILED", "TICKET", TICKET_ID,
                "level=" + level + " error=CannotAcquireLockException", null);
        verifyNoMoreInteractions(audit);
        verifyNoInteractions(dao, notifications);
    }

    @Test
    void theRecordOfAFailureIsATransactionOfItsOwnBecauseTheAttemptWasRolledBack() throws Exception {
        Transactional annotation = EscalationStarterImpl.class
                .getMethod("recordFailure", long.class, String.class, RuntimeException.class)
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }
}
