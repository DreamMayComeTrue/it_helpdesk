package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.annotation.Transactional;

/**
 * The start of an alert with its second attempt, the alerts page and the
 * acknowledgement, with mocked DAOs and a fixed clock. What one attempt writes
 * is in EscalationStarterImplTest.
 */
class EscalationServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final long FARID = 2;
    private static final long NORAINI = 1;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final EscalationDao dao = mock(EscalationDao.class);
    private final EscalationStarter starter = mock(EscalationStarter.class);
    private final NotificationDao notifications = mock(NotificationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
    private final EscalationServiceImpl service = new EscalationServiceImpl(dao, starter, audit, clock);
    /** The service with the real starter behind it, so a start goes all the way to the mocked DAOs. */
    private final EscalationServiceImpl whole = new EscalationServiceImpl(dao,
            new EscalationStarterImpl(dao, notifications, audit, clock), audit, clock);

    // ---- fixtures ----

    private static TicketUrgencyState open(String urgencyLevel) {
        return new TicketUrgencyState(TICKET_ID, "OPEN", urgencyLevel);
    }

    private static AlertRow row(long escalationId, long ticketId, String ticketStatus, LocalDateTime acknowledgedAt) {
        return new AlertRow(escalationId, ticketId, "LIFE_SAFETY", 1, "IN_APP", NOW.minusMinutes(escalationId),
                "Farid Rahman", acknowledgedAt, acknowledgedAt == null ? null : "Noraini Hassan", ticketStatus,
                "Block A", "Block A escalator");
    }

    /** The failures that pass by themselves: the loser of a deadlock, and a lock that was not given in time. */
    @SuppressWarnings("deprecation")
    static Stream<TransientDataAccessException> failuresThatMayPass() {
        return Stream.of(
                new DeadlockLoserDataAccessException("Deadlock found when trying to get lock", null),
                new CannotAcquireLockException("Lock wait timeout exceeded"),
                new QueryTimeoutException("Statement cancelled"));
    }

    /**
     * Makes the mocked DAO answer the two reads of the alerts page as the two statements
     * do: waiting rows oldest first, the others newest first, each cut at its limit.
     */
    private void stored(List<AlertRow> rows) {
        Comparator<AlertRow> oldestFirst = Comparator.comparing(AlertRow::sentAt)
                .thenComparingLong(AlertRow::escalationId);
        when(dao.waiting(anyInt())).thenAnswer(invocation -> rows.stream().filter(AlertRow::waiting)
                .sorted(oldestFirst).limit(invocation.getArgument(0, Integer.class)).toList());
        when(dao.recent(anyInt())).thenAnswer(invocation -> rows.stream().filter(row -> !row.waiting())
                .sorted(oldestFirst.reversed()).limit(invocation.getArgument(0, Integer.class)).toList());
        when(dao.countWaiting()).thenAnswer(invocation -> rows.stream().filter(AlertRow::waiting).count());
    }

    // ---- start: the level, and one attempt when nothing fails ----

    @ParameterizedTest
    @ValueSource(strings = {"LIFE_SAFETY", "ACCESS_CRITICAL"})
    void aStartIsOneAttemptOfTheStarterWhenNothingFails(String level) {
        service.start(TICKET_ID, level, false);

        verify(starter).startFirstStep(TICKET_ID, level, false);
        verifyNoMoreInteractions(starter);
        // The service itself reads and writes nothing for a start.
        verifyNoInteractions(dao, audit);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"NONE", "", "life_safety", "CRITICAL", "LIFE_SAFETY' OR '1'='1"})
    void aLevelThatIsNotOneOfTheTwoNeverReachesTheDatabase(String level) {
        service.start(TICKET_ID, level, true);

        verifyNoInteractions(starter);
        verifyNoInteractions(dao);
        verifyNoInteractions(audit);
    }

    // ---- start: a failure that may pass is tried once more ----

    @ParameterizedTest
    @MethodSource("failuresThatMayPass")
    void anAttemptThatFailedForAReasonThatMayPassIsMadeOnceMore(TransientDataAccessException failure) {
        doThrow(failure).doNothing().when(starter).startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        assertThatCode(() -> service.start(TICKET_ID, "LIFE_SAFETY", true)).doesNotThrowAnyException();

        verify(starter, times(2)).startFirstStep(TICKET_ID, "LIFE_SAFETY", true);
        // The second attempt went through: there is no failure to record.
        verify(starter, never()).recordFailure(anyLong(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("failuresThatMayPass")
    void aStartThatFailsTwiceIsRecordedAndNotTriedAThirdTime(TransientDataAccessException failure) {
        doThrow(failure).when(starter).startFirstStep(TICKET_ID, "ACCESS_CRITICAL", false);

        assertThatCode(() -> service.start(TICKET_ID, "ACCESS_CRITICAL", false)).doesNotThrowAnyException();

        verify(starter, times(EscalationServiceImpl.MAX_ATTEMPTS)).startFirstStep(TICKET_ID, "ACCESS_CRITICAL", false);
        verify(starter).recordFailure(TICKET_ID, "ACCESS_CRITICAL", failure);
        verifyNoMoreInteractions(starter);
    }

    @Test
    void thereAreTwoAttemptsAtMost() {
        assertThat(EscalationServiceImpl.MAX_ATTEMPTS).isEqualTo(2);
    }

    @Test
    void aFailureThatWillNotPassByItselfIsRecordedWithoutASecondAttempt() {
        IllegalStateException failure = new IllegalStateException("escalations insert returned no id");
        doThrow(failure).when(starter).startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        assertThatCode(() -> service.start(TICKET_ID, "LIFE_SAFETY", true)).doesNotThrowAnyException();

        verify(starter, times(1)).startFirstStep(anyLong(), any(), anyBoolean());
        verify(starter).recordFailure(TICKET_ID, "LIFE_SAFETY", failure);
    }

    @Test
    void aFailureToRecordTheFailureStaysInsideTheServiceToo() {
        doThrow(new IllegalStateException("database is away")).when(starter)
                .startFirstStep(anyLong(), any(), anyBoolean());
        doThrow(new IllegalStateException("database is still away")).when(starter)
                .recordFailure(anyLong(), any(), any());

        assertThatCode(() -> service.start(TICKET_ID, "LIFE_SAFETY", true)).doesNotThrowAnyException();
    }

    @Test
    void theStartOpensNoTransactionOfItsOwnSoThatEveryAttemptIsANewOne() throws Exception {
        // Inside one surrounding transaction a second attempt would run in the one that just failed.
        assertThat(EscalationServiceImpl.class.getMethod("start", long.class, String.class, boolean.class)
                .getAnnotation(Transactional.class)).isNull();
        assertThat(EscalationServiceImpl.class.getAnnotation(Transactional.class)).isNull();
    }

    // ---- start: the service and the starter together ----

    @ParameterizedTest
    @MethodSource("failuresThatMayPass")
    void whenTheDatabaseRefusesTheFirstAttemptTheRowsAreStillWrittenByTheSecond(TransientDataAccessException lost) {
        when(dao.lockTicket(TICKET_ID)).thenThrow(lost).thenReturn(Optional.of(open("LIFE_SAFETY")));
        when(dao.firstOnDuty("TECHNICIAN")).thenReturn(Optional.of(FARID));

        assertThatCode(() -> whole.start(TICKET_ID, "LIFE_SAFETY", true)).doesNotThrowAnyException();

        verify(dao, times(2)).lockTicket(TICKET_ID);
        verify(dao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, FARID, "IN_APP", NOW);
        verify(notifications).insert(FARID, TICKET_ID, "Urgent: ticket #7 needs attention now (life safety).");
        verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=1", null);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aDeadlockInTheMiddleOfTheFirstAttemptIsFollowedByAWholeSecondAttempt() {
        // The insert needs the row of the person contacted, which a status change may hold.
        when(dao.lockTicket(TICKET_ID)).thenReturn(Optional.of(open("ACCESS_CRITICAL")));
        when(dao.firstOnDuty("TECHNICIAN")).thenReturn(Optional.of(FARID));
        when(dao.firstOnDuty("ADMIN")).thenReturn(Optional.of(NORAINI));
        when(dao.insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, NORAINI, "IN_APP", NOW))
                .thenThrow(new CannotAcquireLockException("Deadlock found when trying to get lock"))
                .thenReturn(12L);

        whole.start(TICKET_ID, "ACCESS_CRITICAL", true);

        // Both rows again in the second attempt; the first attempt was rolled back as a whole.
        verify(dao, times(2)).insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, FARID, "IN_APP", NOW);
        verify(dao, times(2)).insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, NORAINI, "IN_APP", NOW);
        verify(audit, times(1)).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=ACCESS_CRITICAL verified=true step=1 channel=IN_APP contacts=2", null);
        verify(audit, never()).log(any(), eq("ESCALATION_FAILED"), any(), any(), any(), any());
    }

    @Test
    @SuppressWarnings("deprecation")
    void whenTheDatabaseRefusesBothAttemptsTheFailureIsAuditedAndNothingLeavesTheService() {
        when(dao.lockTicket(TICKET_ID))
                .thenThrow(new DeadlockLoserDataAccessException("Deadlock found when trying to get lock", null));

        assertThatCode(() -> whole.start(TICKET_ID, "LIFE_SAFETY", true)).doesNotThrowAnyException();

        verify(dao, times(2)).lockTicket(TICKET_ID);
        verify(dao, never()).insertStep(anyLong(), any(), anyInt(), any(), any(), any());
        verifyNoInteractions(notifications);
        // The system is the actor; the detail is the level and a class name.
        verify(audit).log(null, "ESCALATION_FAILED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY error=DeadlockLoserDataAccessException", null);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aFailureWhileStartingNeverLeavesTheServiceAndIsAudited() {
        when(dao.lockTicket(TICKET_ID)).thenThrow(new IllegalStateException("database is away"));

        assertThatCode(() -> whole.start(TICKET_ID, "LIFE_SAFETY", true)).doesNotThrowAnyException();

        // Not a failure that passes: one attempt.
        verify(dao, times(1)).lockTicket(TICKET_ID);
        verify(audit).log(null, "ESCALATION_FAILED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY error=IllegalStateException", null);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aFailureAfterTheFirstRowLeavesNoStartedAuditAndIsRecordedAsFailed() {
        when(dao.lockTicket(TICKET_ID)).thenReturn(Optional.of(open("ACCESS_CRITICAL")));
        when(dao.firstOnDuty("TECHNICIAN")).thenReturn(Optional.of(FARID));
        when(dao.firstOnDuty("ADMIN")).thenReturn(Optional.of(NORAINI));
        doThrow(new IllegalStateException("database is away"))
                .when(notifications).insert(eq(NORAINI), any(), any());

        assertThatCode(() -> whole.start(TICKET_ID, "ACCESS_CRITICAL", true)).doesNotThrowAnyException();

        // The transaction is rolled back as a whole; the audit row of a finished start is never written.
        verify(audit, never()).log(any(), eq("ESCALATION_STARTED"), any(), any(), any(), any());
        verify(audit).log(null, "ESCALATION_FAILED", "TICKET", TICKET_ID,
                "level=ACCESS_CRITICAL error=IllegalStateException", null);
    }

    @Test
    void theAuditRowOfAFailureNeverHoldsTheMessageOfTheException() {
        when(dao.lockTicket(TICKET_ID)).thenThrow(new CannotAcquireLockException(
                "PreparedStatementCallback; SQL [SELECT id, status FROM tickets]; secret text"));

        whole.start(TICKET_ID, "LIFE_SAFETY", true);

        verify(audit).log(null, "ESCALATION_FAILED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY error=CannotAcquireLockException", null);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aSecondStartThatFindsTheAlertOfTheFirstWritesNothingAndRecordsNoFailure() {
        when(dao.lockTicket(TICKET_ID)).thenReturn(Optional.of(open("LIFE_SAFETY")));
        when(dao.exists(TICKET_ID, "LIFE_SAFETY")).thenReturn(true);

        whole.start(TICKET_ID, "LIFE_SAFETY", true);

        verify(dao, never()).insertStep(anyLong(), any(), anyInt(), any(), any(), any());
        verifyNoInteractions(notifications, audit);
    }

    // ---- the alerts page ----

    @Test
    void staffGetTheWaitingAlertsAndTheOtherRecentOnesFromTwoReads() {
        AlertRow waitingOpen = row(1, 7, "OPEN", null);
        AlertRow waitingInProgress = row(2, 6, "IN_PROGRESS", null);
        AlertRow acknowledged = row(3, 5, "OPEN", NOW.minusMinutes(1));
        AlertRow neverAcknowledgedButClosed = row(4, 4, "CLOSED", null);
        AlertRow cancelled = row(5, 3, "CANCELLED", null);
        when(dao.waiting(200)).thenReturn(List.of(waitingInProgress, waitingOpen));
        when(dao.recent(100)).thenReturn(List.of(acknowledged, neverAcknowledgedButClosed, cancelled));

        AlertsView forTechnician = service.alerts(TECH, IP);
        AlertsView forAdmin = service.alerts(ADMIN, IP);

        // In the order of the DAO: the alert that has waited longest comes first.
        assertThat(forTechnician.waiting()).containsExactly(waitingInProgress, waitingOpen);
        assertThat(forTechnician.recent()).containsExactly(acknowledged, neverAcknowledgedButClosed, cancelled);
        assertThat(forTechnician.moreWaiting()).isZero();
        assertThat(forTechnician.empty()).isFalse();
        // Every staff member sees every alert: the same lists for an admin.
        assertThat(forAdmin).isEqualTo(forTechnician);
        verify(dao, times(2)).waiting(EscalationServiceImpl.WAITING_LIMIT);
        verify(dao, times(2)).recent(EscalationServiceImpl.RECENT_LIMIT);
        // The list is not full, so there is nothing more to count.
        verify(dao, never()).countWaiting();
        verifyNoInteractions(audit);
    }

    @Test
    void anOldWaitingAlertIsStillListedWhenAHundredAndOneNewerRowsWereAcknowledged() {
        // SEC-1: the old alert used to fall out of the newest hundred rows and was never shown again.
        List<AlertRow> rows = new ArrayList<>();
        AlertRow old = new AlertRow(1, 7, "LIFE_SAFETY", 1, "IN_APP", NOW.minusDays(30), "Farid Rahman", null, null,
                "OPEN", "Block A", "Block A escalator");
        rows.add(old);
        for (long id = 2; id <= 102; id++) {
            rows.add(new AlertRow(id, 100 + id, "ACCESS_CRITICAL", 1, "IN_APP", NOW.minusMinutes(200 - id),
                    "Farid Rahman", NOW.minusMinutes(150 - id), "Noraini Hassan", "IN_PROGRESS", "Block A",
                    "Block A lift"));
        }
        stored(rows);

        AlertsView view = service.alerts(TECH, IP);

        assertThat(view.waiting()).containsExactly(old);
        assertThat(view.moreWaiting()).isZero();
        // The newest hundred of the others, and none of them waits.
        assertThat(view.recent()).hasSize(100).doesNotContain(old).noneMatch(AlertRow::waiting);
        assertThat(view.recent().get(0).escalationId()).isEqualTo(102);
    }

    @Test
    void theWaitingAlertsAreListedOldestFirst() {
        AlertRow newest = row(1, 7, "OPEN", null);
        AlertRow oldest = row(30, 9, "IN_PROGRESS", null);
        AlertRow between = row(10, 8, "OPEN", null);
        stored(List.of(newest, oldest, between));

        assertThat(service.alerts(ADMIN, IP).waiting()).containsExactly(oldest, between, newest);
    }

    @Test
    void whenMoreAlertsWaitThanTheListHoldsThePageIsToldHowManyAreLeftOut() {
        List<AlertRow> rows = new ArrayList<>();
        for (long id = 1; id <= 212; id++) {
            rows.add(row(id, 1000 + id, "OPEN", null));
        }
        stored(rows);

        AlertsView view = service.alerts(ADMIN, IP);

        assertThat(view.waiting()).hasSize(EscalationServiceImpl.WAITING_LIMIT);
        assertThat(view.moreWaiting()).isEqualTo(12);
        // The ones that have waited longest are the ones shown.
        assertThat(view.waiting().get(0).escalationId()).isEqualTo(212);
        verify(dao).countWaiting();
    }

    @Test
    void aListThatIsExactlyFullLeavesNothingOut() {
        List<AlertRow> rows = new ArrayList<>();
        for (long id = 1; id <= 200; id++) {
            rows.add(row(id, 1000 + id, "OPEN", null));
        }
        stored(rows);

        AlertsView view = service.alerts(ADMIN, IP);

        assertThat(view.waiting()).hasSize(200);
        assertThat(view.moreWaiting()).isZero();
    }

    @Test
    void aRowAcknowledgedBetweenTheTwoReadsNeverMakesTheNumberLeftOutNegative() {
        List<AlertRow> full = new ArrayList<>();
        for (long id = 1; id <= 200; id++) {
            full.add(row(id, 1000 + id, "OPEN", null));
        }
        when(dao.waiting(200)).thenReturn(full);
        when(dao.countWaiting()).thenReturn(199L);
        when(dao.recent(100)).thenReturn(List.of());

        assertThat(service.alerts(ADMIN, IP).moreWaiting()).isZero();
    }

    @Test
    void theLimitsOfTheTwoListsAreTheirOwn() {
        assertThat(EscalationServiceImpl.WAITING_LIMIT).isEqualTo(200);
        assertThat(EscalationServiceImpl.RECENT_LIMIT).isEqualTo(100);
    }

    @Test
    void withoutAnyEscalationThePageIsEmpty() {
        when(dao.waiting(200)).thenReturn(List.of());
        when(dao.recent(100)).thenReturn(List.of());

        AlertsView view = service.alerts(ADMIN, IP);

        assertThat(view.waiting()).isEmpty();
        assertThat(view.recent()).isEmpty();
        assertThat(view.empty()).isTrue();
    }

    @Test
    void aUserIsRefusedTheAlertsAndTheAttemptIsAuditedWithTheAddressOfTheRequest() {
        assertThatThrownBy(() -> service.alerts(USER, IP)).isInstanceOf(ForbiddenException.class);

        verify(audit).log(USER.id(), "ALERT_ACCESS_DENIED", "ESCALATION", null, "list", IP);
        verifyNoMoreInteractions(audit);
        verifyNoInteractions(dao);
    }

    @Test
    void nobodyAtAllIsRefusedToo() {
        assertThatThrownBy(() -> service.alerts(null, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.acknowledge(null, 4, IP)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(dao);
    }

    // ---- acknowledge ----

    @Test
    void anAcknowledgementClosesEveryWaitingRowOfTheTicketAndIsAudited() {
        // Escalation 4 is one of two rows of ticket 6: the technician and the admin were both contacted.
        when(dao.findById(4)).thenReturn(Optional.of(new EscalationRef(4, 6, "ACCESS_CRITICAL", null)));
        when(dao.acknowledgeTicket(6, TECH.id(), NOW)).thenReturn(2);

        AlertAck result = service.acknowledge(TECH, 4, IP);

        assertThat(result).isEqualTo(new AlertAck(6, 2));
        assertThat(result.acknowledgedNow()).isTrue();
        verify(dao).acknowledgeTicket(6, TECH.id(), NOW);
        verify(audit).log(TECH.id(), "ALERT_ACKNOWLEDGED", "TICKET", 6L, "escalation=4 rows=2", IP);
        verifyNoMoreInteractions(audit);
        verifyNoInteractions(starter);
    }

    @Test
    void anyStaffMemberMayAcknowledgeNotOnlyThePersonContacted() {
        when(dao.findById(4)).thenReturn(Optional.of(new EscalationRef(4, 7, "LIFE_SAFETY", null)));
        when(dao.acknowledgeTicket(7, ADMIN.id(), NOW)).thenReturn(1);

        assertThat(service.acknowledge(ADMIN, 4, IP)).isEqualTo(new AlertAck(7, 1));

        verify(audit).log(ADMIN.id(), "ALERT_ACKNOWLEDGED", "TICKET", 7L, "escalation=4 rows=1", IP);
    }

    @Test
    void aSecondAcknowledgementChangesNothingAndIsNotAudited() {
        when(dao.findById(4)).thenReturn(Optional.of(new EscalationRef(4, 7, "LIFE_SAFETY", NOW.minusMinutes(2))));
        when(dao.acknowledgeTicket(7, TECH.id(), NOW)).thenReturn(0);

        AlertAck result = service.acknowledge(TECH, 4, IP);

        assertThat(result).isEqualTo(new AlertAck(7, 0));
        assertThat(result.acknowledgedNow()).isFalse();
        verifyNoInteractions(audit);
    }

    @Test
    void anUnknownAlertIsNotFoundAndNothingIsChanged() {
        when(dao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.acknowledge(TECH, 99, IP)).isInstanceOf(NotFoundException.class);

        verify(dao, never()).acknowledgeTicket(anyLong(), anyLong(), any());
        verifyNoInteractions(audit);
    }

    @Test
    void aUserCannotAcknowledgeAndTheAttemptIsAudited() {
        assertThatThrownBy(() -> service.acknowledge(USER, 4, IP)).isInstanceOf(ForbiddenException.class);

        verify(audit).log(USER.id(), "ALERT_ACCESS_DENIED", "ESCALATION", 4L, "ack", IP);
        verifyNoMoreInteractions(audit);
        // Not even whether the alert exists is looked up for a user.
        verifyNoInteractions(dao);
    }

    @Test
    void acknowledgeKeepsTheAuditRowOfARefusal() throws Exception {
        Transactional annotation = EscalationServiceImpl.class
                .getMethod("acknowledge", SessionUser.class, long.class, String.class)
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.noRollbackFor()).containsExactly(ForbiddenException.class);
    }

    // ---- what an alert row says about itself ----

    @Test
    void anAlertWaitsOnlyWhileNobodyAcknowledgedItAndTheTicketIsStillActive() {
        assertThat(row(1, 7, "OPEN", null).waiting()).isTrue();
        assertThat(row(1, 7, "IN_PROGRESS", null).waiting()).isTrue();
        assertThat(row(1, 7, "OPEN", NOW).waiting()).isFalse();
        assertThat(row(1, 7, "RESOLVED", null).waiting()).isFalse();
        assertThat(row(1, 7, "CLOSED", null).waiting()).isFalse();
        assertThat(row(1, 7, "CANCELLED", null).waiting()).isFalse();
    }

    @Test
    void anAlertRowCarriesNoTicketText() {
        assertThat(java.util.Arrays.stream(AlertRow.class.getRecordComponents()).map(c -> c.getName()))
                .doesNotContain("title", "description", "ticketTitle", "resolutionNote");
    }
}
