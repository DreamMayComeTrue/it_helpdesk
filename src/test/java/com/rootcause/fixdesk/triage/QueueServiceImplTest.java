package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.NOON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.workflow.WorkRules;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

/**
 * The queue, the override, the assignment, the workload and the assessment card
 * (AC-34 to AC-37, AC-39): who gets what, the order of the checks, and what is
 * written. The ranker, the view rule and the work rule are the real ones.
 */
class QueueServiceImplTest {

    private static final String IP = "10.0.0.7";
    private static final long TICKET_ID = 7;
    private static final String TITLE = "Projector will not turn on";
    private static final String REASON = "The dean's lecture starts in ten minutes.";

    private static final SessionUser ADMIN = new SessionUser(1, "Noraini", Role.ADMIN);
    private static final SessionUser FARID = new SessionUser(2, "Farid", Role.TECHNICIAN);
    private static final SessionUser MEI_LING = new SessionUser(3, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser OWNER = new SessionUser(8, "Siti", Role.USER);
    private static final SessionUser STRANGER = new SessionUser(5, "Aina", Role.USER);

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

    private final TriageProperties properties = TriageFixtures.defaults();
    private final TriageDao triageDao = mock(TriageDao.class);
    private final AiDecisionDao aiDecisionDao = mock(AiDecisionDao.class);
    private final TicketDao ticketDao = mock(TicketDao.class);
    private final AuditService auditService = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final QueueRanker ranker = new QueueRanker(properties, Clock.fixed(NOON.atZone(ZONE).toInstant(), ZONE));

    private final QueueServiceImpl service = new QueueServiceImpl(triageDao, aiDecisionDao, ticketDao, ranker,
            new OwnershipChecker(), new WorkRules(), auditService, properties, events);

    // ---- fixtures ----

    private static Ticket ticket(String status, Long assigneeId, String priority, Integer score, String source,
                                 String urgency) {
        return new Ticket(TICKET_ID, TITLE, "The projector shows no light.", 2, 4, null, OWNER.id(), assigneeId,
                status, priority, score, source, urgency, false, true, null, null, null, NOON.minusMinutes(30),
                NOON.minusMinutes(30), null, "Projector / AV", "Lecture Room 1", "Block A", "Siti",
                assigneeId == null ? null : "Farid");
    }

    private void theTicketIs(Ticket ticket) {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
    }

    private void anOpenTicket() {
        theTicketIs(ticket("OPEN", null, "LOW", 30, "RULES", "NONE"));
    }

    private static QueueRowData row(long id, String status, String priority, Integer score, String urgency,
                                    Long assigneeId, long minutesAgo) {
        return new QueueRowData(id, "Ticket " + id, status, priority, score, score == null ? null : "RULES",
                urgency, "LIFE_SAFETY".equals(urgency), "LIFE_SAFETY".equals(urgency) ? Boolean.FALSE : null,
                NOON.minusMinutes(minutesAgo), assigneeId, null, "Network", "Computer Lab 2", "Block A",
                assigneeId == null ? null : "Farid", score == null ? null : "Rules: category weight 70");
    }

    private void nothingWasWritten() {
        verify(triageDao, never()).applyOverride(anyLong(), anyString(), anyInt());
        verify(triageDao, never()).assign(anyLong(), anyLong());
        verify(aiDecisionDao, never()).insert(anyLong(), any(), anyInt(), any(), any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    private void theAttemptWasAudited(SessionUser actor, String attempt) {
        verify(auditService).log(actor.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, attempt, IP);
        verifyNoMoreInteractions(auditService);
    }

    // =====================================================================
    // The queue (AC-34)
    // =====================================================================

    @Test
    void aTechnicianGetsFreeOpenTicketsTheirOwnOpenTicketsAndTheirOwnTicketsInProgress() {
        when(triageDao.waitingForTechnician(FARID.id())).thenReturn(List.of(
                row(1, "OPEN", "HIGH", 60, "NONE", null, 15),
                row(2, "OPEN", "LOW", 30, "NONE", FARID.id(), 2880)));
        when(triageDao.inProgressFor(FARID.id())).thenReturn(List.of(
                row(5, "IN_PROGRESS", "HIGH", 70, "NONE", FARID.id(), 30)));

        QueueView queue = service.queue(FARID);

        assertThat(queue.waiting()).extracting(QueueRow::id).containsExactly(1L, 2L);
        assertThat(queue.inProgress()).extracting(QueueRow::id).containsExactly(5L);
        assertThat(queue.admin()).isFalse();
        assertThat(queue.ranked()).isTrue();
        verify(triageDao).waitingForTechnician(FARID.id());
        verify(triageDao).inProgressFor(FARID.id());
        verify(triageDao, never()).waitingAll();
        verify(triageDao, never()).inProgressAll();
    }

    @Test
    void anAdminGetsEveryOpenTicketAndEveryTicketInProgress() {
        when(triageDao.waitingAll()).thenReturn(List.of(
                row(1, "OPEN", "HIGH", 60, "NONE", null, 15),
                row(2, "OPEN", "LOW", 30, "NONE", MEI_LING.id(), 20)));
        when(triageDao.inProgressAll()).thenReturn(List.of(
                row(5, "IN_PROGRESS", "HIGH", 70, "NONE", FARID.id(), 30),
                row(6, "IN_PROGRESS", "HIGH", 70, "NONE", MEI_LING.id(), 40)));

        QueueView queue = service.queue(ADMIN);

        assertThat(queue.waiting()).extracting(QueueRow::id).containsExactly(1L, 2L);
        assertThat(queue.inProgress()).extracting(QueueRow::id).containsExactlyInAnyOrder(5L, 6L);
        assertThat(queue.admin()).isTrue();
        verify(triageDao, never()).waitingForTechnician(anyLong());
        verify(triageDao, never()).inProgressFor(anyLong());
    }

    @Test
    void aRowOfSomebodyElsesTicketNeverReachesATechnicianEvenIfTheQueryReturnedIt() {
        // The second lock behind the WHERE clause of the query.
        when(triageDao.waitingForTechnician(FARID.id())).thenReturn(List.of(
                row(1, "OPEN", "HIGH", 60, "NONE", null, 15),
                row(2, "OPEN", "HIGH", 60, "NONE", MEI_LING.id(), 15)));
        when(triageDao.inProgressFor(FARID.id())).thenReturn(List.of(
                row(5, "IN_PROGRESS", "HIGH", 70, "NONE", MEI_LING.id(), 30),
                row(6, "IN_PROGRESS", "HIGH", 70, "NONE", null, 30)));

        QueueView queue = service.queue(FARID);

        assertThat(queue.waiting()).extracting(QueueRow::id).containsExactly(1L);
        assertThat(queue.inProgress()).isEmpty();
    }

    @Test
    void theWaitingTicketsAreRankedByUrgencyThenEffectiveScoreThenAge() {
        when(triageDao.waitingAll()).thenReturn(List.of(
                row(1, "OPEN", "HIGH", 60, "NONE", null, 15),
                row(2, "OPEN", "LOW", 30, "NONE", null, 2880),
                row(6, "OPEN", "CRITICAL", 85, "ACCESS_CRITICAL", null, 25),
                row(7, "OPEN", "CRITICAL", 90, "LIFE_SAFETY", null, 3),
                row(8, "OPEN", "MEDIUM", 35, "NONE", null, 60)));

        QueueView queue = service.queue(ADMIN);

        // Life safety, access critical, 60, then 30 + 20 aging, then 35 + 1 aging.
        assertThat(queue.waiting()).extracting(QueueRow::id).containsExactly(7L, 6L, 1L, 2L, 8L);
        assertThat(queue.ranked()).isTrue();
        QueueRow old = queue.waiting().get(3);
        assertThat(old.effectiveScore()).isEqualTo(50);
        assertThat(old.agingPoints()).isEqualTo(20);
        assertThat(old.colour()).isEqualTo(WaitingColour.AMBER);
        assertThat(old.waitingText()).isEqualTo("2 d");
        assertThat(queue.waiting().get(0).unverified()).as("danger_now is false").isTrue();
    }

    @Test
    void withOneWaitingTicketTheQueueIsInArrivalOrderAndSaysSo() {
        when(triageDao.waitingAll()).thenReturn(List.of(row(1, "OPEN", "HIGH", 60, "NONE", null, 15)));

        QueueView queue = service.queue(ADMIN);

        assertThat(queue.ranked()).isFalse();
        assertThat(queue.waiting()).hasSize(1);
    }

    @Test
    void theArrivalOrderNoteDependsOnTheWaitingTicketsOnly() {
        when(triageDao.waitingAll()).thenReturn(List.of(row(1, "OPEN", "HIGH", 60, "NONE", null, 15)));
        when(triageDao.inProgressAll()).thenReturn(List.of(
                row(5, "IN_PROGRESS", "HIGH", 70, "NONE", FARID.id(), 30),
                row(6, "IN_PROGRESS", "HIGH", 70, "NONE", MEI_LING.id(), 40)));

        assertThat(service.queue(ADMIN).ranked()).isFalse();
    }

    @Test
    void everyWaitingTicketCanBeStartedFromTheQueueAndNoTicketInProgress() {
        when(triageDao.waitingForTechnician(FARID.id())).thenReturn(List.of(
                row(1, "OPEN", "HIGH", 60, "NONE", null, 15),
                row(2, "OPEN", "PENDING", null, "NONE", FARID.id(), 5)));
        when(triageDao.inProgressFor(FARID.id())).thenReturn(List.of(
                row(5, "IN_PROGRESS", "HIGH", 70, "NONE", FARID.id(), 30)));

        QueueView queue = service.queue(FARID);

        // Also a ticket that is still being assessed can be started.
        assertThat(queue.waiting()).extracting(QueueRow::canStart).containsExactly(true, true);
        assertThat(queue.inProgress()).extracting(QueueRow::canStart).containsExactly(false);
    }

    @Test
    void anEmptyQueueIsNotRankedAndHasNoRows() {
        QueueView queue = service.queue(FARID);

        assertThat(queue.waiting()).isEmpty();
        assertThat(queue.inProgress()).isEmpty();
        assertThat(queue.ranked()).isFalse();
    }

    @Test
    void aUserIsRefusedTheQueueByTheServiceItself() {
        assertThatThrownBy(() -> service.queue(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.queue(null)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(triageDao);
    }

    @Test
    void aUserWhoGetsPastTheRouteGuardToTheQueueIsOnRecord() {
        assertThatThrownBy(() -> service.queue(OWNER)).isInstanceOf(ForbiddenException.class);

        // A fixed code, no entity and no address: the method reads a list and is given none.
        verify(auditService).log(OWNER.id(), "ACCESS_DENIED", null, null, "queue", null);
        verifyNoMoreInteractions(auditService);
    }

    @Test
    void aRefusedRequestWithNobodySignedInHasNobodyToRecord() {
        assertThatThrownBy(() -> service.queue(null)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.workload(null)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(auditService);
    }

    @Test
    void staffWhoOpenTheQueueAreNotRecordedAsRefused() {
        service.queue(FARID);
        service.queue(ADMIN);
        service.workload(ADMIN);

        verifyNoInteractions(auditService);
    }

    // =====================================================================
    // Override (AC-35)
    // =====================================================================

    @Test
    void anOverrideSetsTheSourceAdminTheBandFloorScoreANewDecisionRowAndAnAuditRow() {
        anOpenTicket();
        when(triageDao.applyOverride(TICKET_ID, "HIGH", 60)).thenReturn(1);
        when(triageDao.findUrgencyFlags(TICKET_ID)).thenReturn(Optional.of(new UrgencyFlags(false, true)));

        service.override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);

        InOrder order = inOrder(triageDao, aiDecisionDao, auditService);
        order.verify(triageDao).applyOverride(TICKET_ID, "HIGH", 60);
        // A new row with the admin's reason; the two answers of the last assessment are carried over.
        order.verify(aiDecisionDao).insert(TICKET_ID, "HIGH", 60, REASON, false, true, "ADMIN", null);
        order.verify(auditService).log(ADMIN.id(), "PRIORITY_OVERRIDDEN", "TICKET", TICKET_ID, "LOW -> HIGH", IP);
        verifyNoMoreInteractions(auditService);
        // Rows are only added: nothing reads, changes or removes the earlier decisions.
        verify(aiDecisionDao, never()).findByTicket(anyLong(), anyInt());
        verifyNoInteractions(events);
    }

    @ParameterizedTest
    @CsvSource({"CRITICAL, 80", "HIGH, 60", "MEDIUM, 35", "LOW, 0"})
    void theScoreOfAnOverrideIsTheLowestOfItsBand(Priority priority, int score) {
        anOpenTicket();
        when(triageDao.applyOverride(TICKET_ID, priority.name(), score)).thenReturn(1);

        service.override(ADMIN, TICKET_ID, priority, REASON, IP);

        verify(triageDao).applyOverride(TICKET_ID, priority.name(), score);
    }

    @Test
    void theBandFloorFollowsTheSettings() {
        TriageProperties strict = TriageFixtures.bind(Map.of("triage.bands.critical", "95",
                "triage.bands.high", "75", "triage.bands.medium", "50"));
        QueueServiceImpl tuned = new QueueServiceImpl(triageDao, aiDecisionDao, ticketDao, ranker,
                new OwnershipChecker(), new WorkRules(), auditService, strict, events);
        anOpenTicket();
        when(triageDao.applyOverride(TICKET_ID, "HIGH", 75)).thenReturn(1);

        tuned.override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);

        verify(triageDao).applyOverride(TICKET_ID, "HIGH", 75);
    }

    @Test
    void theAuditDetailOfAnOverrideNeverHoldsTheReasonOrTheTitle() {
        anOpenTicket();
        when(triageDao.applyOverride(anyLong(), anyString(), anyInt())).thenReturn(1);

        service.override(ADMIN, TICKET_ID, Priority.CRITICAL, REASON, IP);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditService).log(any(), any(), any(), any(), detail.capture(), any());
        assertThat(detail.getValue()).isEqualTo("LOW -> CRITICAL").doesNotContain("dean").doesNotContain(TITLE);
    }

    @Test
    void aTicketThatWasNeverAssessedIsOverriddenFromPendingWithNoAnswersToCarryOver() {
        theTicketIs(ticket("OPEN", null, "PENDING", null, null, "NONE"));
        when(triageDao.applyOverride(TICKET_ID, "MEDIUM", 35)).thenReturn(1);
        when(triageDao.findUrgencyFlags(TICKET_ID)).thenReturn(Optional.of(UrgencyFlags.UNKNOWN));

        service.override(ADMIN, TICKET_ID, Priority.MEDIUM, REASON, IP);

        verify(aiDecisionDao).insert(TICKET_ID, "MEDIUM", 35, REASON, null, null, "ADMIN", null);
        verify(auditService).log(ADMIN.id(), "PRIORITY_OVERRIDDEN", "TICKET", TICKET_ID, "PENDING -> MEDIUM", IP);
    }

    @Test
    void aTicketInProgressCanBeOverriddenToo() {
        theTicketIs(ticket("IN_PROGRESS", FARID.id(), "HIGH", 70, "RULES", "NONE"));
        when(triageDao.applyOverride(TICKET_ID, "LOW", 0)).thenReturn(1);

        service.override(ADMIN, TICKET_ID, Priority.LOW, REASON, IP);

        verify(auditService).log(ADMIN.id(), "PRIORITY_OVERRIDDEN", "TICKET", TICKET_ID, "HIGH -> LOW", IP);
    }

    @Test
    void theReasonIsStoredTrimmed() {
        anOpenTicket();
        when(triageDao.applyOverride(anyLong(), anyString(), anyInt())).thenReturn(1);

        service.override(ADMIN, TICKET_ID, Priority.HIGH, "   " + REASON + "  ", IP);

        verify(aiDecisionDao).insert(TICKET_ID, "HIGH", 60, REASON, null, null, "ADMIN", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED", "CANCELLED"})
    void anOverrideOfAFinishedOrCancelledTicketIsRefusedWithAMessage(String status) {
        theTicketIs(ticket(status, FARID.id(), "HIGH", 70, "RULES", "NONE"));

        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, Priority.LOW, REASON, IP))
                .isInstanceOf(TicketStateException.class).hasMessage(QueueServiceImpl.OVERRIDE_NOT_ACTIVE);

        nothingWasWritten();
        verifyNoInteractions(auditService);
    }

    @Test
    void anOverrideThatLostARaceWritesNoDecisionAndNoAuditRow() {
        // The ticket was resolved between loading it and the UPDATE.
        anOpenTicket();
        when(triageDao.applyOverride(TICKET_ID, "HIGH", 60)).thenReturn(0);

        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP))
                .isInstanceOf(TicketStateException.class).hasMessage(QueueServiceImpl.CHANGED_JUST_NOW);

        verify(aiDecisionDao, never()).insert(anyLong(), any(), anyInt(), any(), any(), any(), any(), any());
        verifyNoInteractions(auditService, events);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "    ", "abcd", "  abcd  "})
    void anOverrideWithoutAReasonOfFiveCharactersIsRefused(String reason) {
        anOpenTicket();

        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, Priority.HIGH, reason, IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, Priority.HIGH, null, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasWritten();
    }

    @Test
    void aReasonOfMoreThanTwoHundredCharactersIsRefusedAndOneOfExactlyTwoHundredIsKept() {
        anOpenTicket();
        when(triageDao.applyOverride(anyLong(), anyString(), anyInt())).thenReturn(1);

        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, Priority.HIGH, "r".repeat(201), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWritten();

        service.override(ADMIN, TICKET_ID, Priority.HIGH, "r".repeat(200), IP);
        verify(aiDecisionDao).insert(TICKET_ID, "HIGH", 60, "r".repeat(200), null, null, "ADMIN", null);
    }

    @Test
    void anOverrideWithoutAPriorityIsRefused() {
        anOpenTicket();

        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, null, REASON, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasWritten();
    }

    @Test
    void aTechnicianIsRefusedTheOverrideByTheServiceItselfAndTheAttemptIsAudited() {
        anOpenTicket();

        assertThatThrownBy(() -> service.override(FARID, TICKET_ID, Priority.CRITICAL, REASON, IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.overridePage(FARID, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        verify(auditService, org.mockito.Mockito.times(2))
                .log(FARID.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "override", IP);
        nothingWasWritten();
        // Refused before anything about the ticket is read.
        verifyNoInteractions(ticketDao);
    }

    @Test
    void theReporterIsRefusedTheOverrideOfTheirOwnTicket() {
        anOpenTicket();

        assertThatThrownBy(() -> service.override(OWNER, TICKET_ID, Priority.CRITICAL, REASON, IP))
                .isInstanceOf(ForbiddenException.class);

        theAttemptWasAudited(OWNER, "override");
        nothingWasWritten();
    }

    @Test
    void anOverrideOfATicketThatDoesNotExistIsA404() {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.overridePage(ADMIN, TICKET_ID, IP)).isInstanceOf(NotFoundException.class);

        nothingWasWritten();
    }

    @Test
    void theOverridePageShowsTheTicketAndItsLastTenDecisions() {
        theTicketIs(ticket("OPEN", FARID.id(), "HIGH", 70, "RULES", "ACCESS_CRITICAL"));
        List<AiDecision> decisions = List.of(new AiDecision(4, "HIGH", 70, "Rules: category weight 70", false,
                false, "RULES", null, NOON));
        when(aiDecisionDao.findByTicket(TICKET_ID, 10)).thenReturn(decisions);

        OverridePage page = service.overridePage(ADMIN, TICKET_ID, IP);

        assertThat(page.decisions()).isEqualTo(decisions);
        TriageTicketSummary summary = page.ticket();
        assertThat(summary.id()).isEqualTo(TICKET_ID);
        assertThat(summary.title()).isEqualTo(TITLE);
        assertThat(summary.priority()).isEqualTo("HIGH");
        assertThat(summary.priorityScore()).isEqualTo(70);
        assertThat(summary.prioritySource()).isEqualTo("RULES");
        assertThat(summary.urgencyLevel()).isEqualTo("ACCESS_CRITICAL");
        assertThat(summary.locationLabel()).isEqualTo("Block A - Lecture Room 1");
        assertThat(summary.statusLabel()).isEqualTo("Open");
        assertThat(summary.assigneeName()).isEqualTo("Farid");
        verifyNoInteractions(auditService);
    }

    @Test
    void theOverridePageOfAClosedTicketIsRefusedWithAMessage() {
        theTicketIs(ticket("CLOSED", FARID.id(), "HIGH", 70, "RULES", "NONE"));

        assertThatThrownBy(() -> service.overridePage(ADMIN, TICKET_ID, IP))
                .isInstanceOf(TicketStateException.class).hasMessage(QueueServiceImpl.OVERRIDE_NOT_ACTIVE);
    }

    // =====================================================================
    // Assign (AC-36)
    // =====================================================================

    @Test
    void anAssignmentKeepsTheTicketOpenAuditsTheChangeAndPublishesTheEvent() {
        anOpenTicket();
        when(triageDao.assign(TICKET_ID, FARID.id())).thenReturn(1);

        service.assign(ADMIN, TICKET_ID, FARID.id(), IP);

        InOrder order = inOrder(triageDao, auditService, events);
        order.verify(triageDao).assign(TICKET_ID, FARID.id());
        order.verify(auditService).log(ADMIN.id(), "TICKET_ASSIGNED", "TICKET", TICKET_ID,
                "assignee 2 (was none)", IP);
        order.verify(events).publishEvent(new TicketAssignedEvent(TICKET_ID, FARID.id(), ADMIN.id()));
        verifyNoMoreInteractions(auditService, events);
        // No status change, no decision row and no override.
        verify(triageDao, never()).applyOverride(anyLong(), anyString(), anyInt());
        verifyNoInteractions(aiDecisionDao);
    }

    @Test
    void aReassignmentOfAnOpenTicketNamesTheEarlierAssignee() {
        theTicketIs(ticket("OPEN", MEI_LING.id(), "LOW", 30, "RULES", "NONE"));
        when(triageDao.assign(TICKET_ID, FARID.id())).thenReturn(1);

        service.assign(ADMIN, TICKET_ID, FARID.id(), IP);

        verify(auditService).log(ADMIN.id(), "TICKET_ASSIGNED", "TICKET", TICKET_ID, "assignee 2 (was 3)", IP);
    }

    @Test
    void whenTheAtomicUpdateMatchesNothingThePersonIsNotAnAssignableTechnician() {
        // A user, an admin, an inactive account, or a technician who is off duty or on leave:
        // the statement itself checks all of that, so the service only sees "0 rows".
        anOpenTicket();
        when(triageDao.assign(TICKET_ID, OWNER.id())).thenReturn(0);

        assertThatThrownBy(() -> service.assign(ADMIN, TICKET_ID, OWNER.id(), IP))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Not an assignable technician");

        verifyNoInteractions(auditService, events);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED"})
    void aTicketThatIsNotOpenCannotBeAssigned(String status) {
        theTicketIs(ticket(status, MEI_LING.id(), "HIGH", 70, "RULES", "NONE"));

        assertThatThrownBy(() -> service.assign(ADMIN, TICKET_ID, FARID.id(), IP))
                .isInstanceOf(TicketStateException.class).hasMessage(QueueServiceImpl.ASSIGN_NOT_OPEN);
        assertThatThrownBy(() -> service.assignPage(ADMIN, TICKET_ID, IP))
                .isInstanceOf(TicketStateException.class).hasMessage(QueueServiceImpl.ASSIGN_NOT_OPEN);

        nothingWasWritten();
        verifyNoInteractions(auditService);
    }

    @Test
    void aTechnicianIsRefusedTheAssignmentByTheServiceItselfAndTheAttemptIsAudited() {
        anOpenTicket();

        assertThatThrownBy(() -> service.assign(FARID, TICKET_ID, FARID.id(), IP))
                .isInstanceOf(ForbiddenException.class);

        theAttemptWasAudited(FARID, "assign");
        nothingWasWritten();
        verifyNoInteractions(ticketDao);
    }

    @Test
    void aUserIsRefusedTheAssignPage() {
        assertThatThrownBy(() -> service.assignPage(STRANGER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        theAttemptWasAudited(STRANGER, "assign");
        verifyNoInteractions(triageDao);
    }

    @Test
    void anAssignmentOfATicketThatDoesNotExistIsA404() {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.assign(ADMIN, TICKET_ID, FARID.id(), IP))
                .isInstanceOf(NotFoundException.class);

        nothingWasWritten();
    }

    @Test
    void theAssignPageOffersTheAssignableTechniciansWithTheirDutyAndCounts() {
        anOpenTicket();
        when(triageDao.assignableTechnicians()).thenReturn(List.of(
                new AssignableTechnician(2, "Farid Rahman", "ON_DUTY"),
                new AssignableTechnician(3, "Tan Mei Ling", "BUSY")));
        when(triageDao.workload()).thenReturn(List.of(
                new TechnicianWorkload(2, "Farid Rahman", "ON_DUTY", 1, 0, 2),
                new TechnicianWorkload(3, "Tan Mei Ling", "BUSY", 0, 3, 0),
                new TechnicianWorkload(4, "Kumar Subramaniam", "ON_LEAVE", 5, 0, 0)));

        AssignPage page = service.assignPage(ADMIN, TICKET_ID, IP);

        // Kumar is on leave: he has a workload row and is not offered.
        assertThat(page.technicians()).containsExactly(
                new TechnicianOption(2, "Farid Rahman", "ON_DUTY", 1, 0),
                new TechnicianOption(3, "Tan Mei Ling", "BUSY", 0, 3));
        assertThat(page.technicians().get(0).label()).isEqualTo("Farid Rahman (On duty, 1 open, 0 in progress)");
        assertThat(page.technicians().get(1).label()).isEqualTo("Tan Mei Ling (Busy, 0 open, 3 in progress)");
        assertThat(page.offers(2)).isTrue();
        assertThat(page.offers(4)).isFalse();
        assertThat(page.ticket().title()).isEqualTo(TITLE);
        assertThat(page.ticket().assigneeId()).isNull();
    }

    @Test
    void aTechnicianWithoutAWorkloadRowIsOfferedWithZeroCounts() {
        anOpenTicket();
        when(triageDao.assignableTechnicians()).thenReturn(List.of(new AssignableTechnician(2, "Farid", "ON_DUTY")));

        assertThat(service.assignPage(ADMIN, TICKET_ID, IP).technicians())
                .containsExactly(new TechnicianOption(2, "Farid", "ON_DUTY", 0, 0));
    }

    // =====================================================================
    // Workload (AC-37)
    // =====================================================================

    @Test
    void theWorkloadIsWhatTheDaoCountedForEveryActiveTechnician() {
        List<TechnicianWorkload> rows = List.of(
                new TechnicianWorkload(2, "Farid Rahman", "ON_DUTY", 1, 0, 2),
                new TechnicianWorkload(4, "Kumar Subramaniam", "ON_LEAVE", 0, 0, 0));
        when(triageDao.workload()).thenReturn(rows);

        assertThat(service.workload(ADMIN)).isEqualTo(rows);
        assertThat(rows.get(0).dutyLabel()).isEqualTo("On duty");
        assertThat(rows.get(1).dutyLabel()).isEqualTo("On leave");
    }

    @Test
    void onlyAnAdminSeesTheWorkload() {
        assertThatThrownBy(() -> service.workload(FARID)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.workload(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.workload(null)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(triageDao);
    }

    @Test
    void aTechnicianOrAUserWhoGetsPastTheRouteGuardToTheWorkloadIsOnRecord() {
        assertThatThrownBy(() -> service.workload(FARID)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.workload(OWNER)).isInstanceOf(ForbiddenException.class);

        verify(auditService).log(FARID.id(), "ACCESS_DENIED", null, null, "workload", null);
        verify(auditService).log(OWNER.id(), "ACCESS_DENIED", null, null, "workload", null);
        verifyNoMoreInteractions(auditService);
    }

    // =====================================================================
    // The assessment card on the ticket page (AC-39)
    // =====================================================================

    @Test
    void staffGetTheAssessmentWithTheNewestReasonAndTheLastFiveDecisions() {
        theTicketIs(ticket("OPEN", null, "HIGH", 70, "RULES", "NONE"));
        List<AiDecision> decisions = List.of(
                new AiDecision(9, "HIGH", 70, "Rules: category weight 70", false, false, "RULES", null, NOON),
                new AiDecision(4, "LOW", 30, "Rules: category weight 30", false, false, "RULES", null,
                        NOON.minusHours(1)));
        when(aiDecisionDao.findByTicket(TICKET_ID, 5)).thenReturn(decisions);

        AssessmentView view = service.assessmentFor(FARID, TICKET_ID, IP).orElseThrow();

        assertThat(view.priority()).isEqualTo("HIGH");
        assertThat(view.score()).isEqualTo(70);
        assertThat(view.source()).isEqualTo("RULES");
        assertThat(view.reason()).isEqualTo("Rules: category weight 70");
        assertThat(view.urgencyLevel()).isEqualTo("NONE");
        assertThat(view.unverified()).isFalse();
        assertThat(view.pending()).isFalse();
        assertThat(view.decisions()).isEqualTo(decisions);
        // The danger answer matters for a life-safety ticket only.
        verify(triageDao, never()).findUrgencyFlags(anyLong());
        verifyNoInteractions(auditService);
    }

    @Test
    void theReporterGetsNoAssessmentAndNothingIsRead() {
        assertThat(service.assessmentFor(OWNER, TICKET_ID, IP)).isEmpty();
        assertThat(service.assessmentFor(null, TICKET_ID, IP)).isEmpty();

        verifyNoInteractions(ticketDao, aiDecisionDao, triageDao, auditService);
    }

    @Test
    void aTechnicianWhoMayNotViewTheTicketIsRefusedAndTheAttemptIsAudited() {
        theTicketIs(ticket("IN_PROGRESS", MEI_LING.id(), "HIGH", 70, "RULES", "NONE"));

        assertThatThrownBy(() -> service.assessmentFor(FARID, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        theAttemptWasAudited(FARID, "assessment");
        verifyNoInteractions(aiDecisionDao);
    }

    @Test
    void anAdminGetsTheAssessmentOfAnyTicket() {
        theTicketIs(ticket("CLOSED", MEI_LING.id(), "HIGH", 70, "ADMIN", "NONE"));

        assertThat(service.assessmentFor(ADMIN, TICKET_ID, IP)).isPresent();
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void aLifeSafetyTicketIsVerifiedOnlyWhenDangerNowIsTrue(boolean dangerNow, boolean unverified) {
        theTicketIs(ticket("OPEN", null, "CRITICAL", 90, "RULES", "LIFE_SAFETY"));
        when(triageDao.findUrgencyFlags(TICKET_ID)).thenReturn(Optional.of(new UrgencyFlags(dangerNow, false)));

        assertThat(service.assessmentFor(FARID, TICKET_ID, IP).orElseThrow().unverified()).isEqualTo(unverified);
    }

    @Test
    void aLifeSafetyTicketWithoutAStoredAnswerCountsAsUnverified() {
        theTicketIs(ticket("OPEN", null, "CRITICAL", 90, "RULES", "LIFE_SAFETY"));
        when(triageDao.findUrgencyFlags(TICKET_ID)).thenReturn(Optional.empty());

        assertThat(service.assessmentFor(FARID, TICKET_ID, IP).orElseThrow().unverified()).isTrue();
    }

    @Test
    void aTicketThatIsStillBeingAssessedHasNoReasonAndNoDecisions() {
        theTicketIs(ticket("OPEN", null, "PENDING", null, null, "NONE"));

        AssessmentView view = service.assessmentFor(FARID, TICKET_ID, IP).orElseThrow();

        assertThat(view.pending()).isTrue();
        assertThat(view.reason()).isNull();
        assertThat(view.score()).isNull();
        assertThat(view.decisions()).isEmpty();
    }

    @Test
    void theAssessmentOfATicketThatDoesNotExistIsA404() {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.assessmentFor(FARID, TICKET_ID, IP)).isInstanceOf(NotFoundException.class);
    }

    // =====================================================================
    // Transactions
    // =====================================================================

    @Test
    void aRefusedAttemptDoesNotRollItsAuditRowBack() throws Exception {
        Transactional override = QueueServiceImpl.class.getMethod("override", SessionUser.class, long.class,
                Priority.class, String.class, String.class).getAnnotation(Transactional.class);
        Transactional assign = QueueServiceImpl.class.getMethod("assign", SessionUser.class, long.class, long.class,
                String.class).getAnnotation(Transactional.class);

        assertThat(override).isNotNull();
        assertThat(override.noRollbackFor()).containsExactly(ForbiddenException.class);
        assertThat(assign).isNotNull();
        assertThat(assign.noRollbackFor()).containsExactly(ForbiddenException.class);
    }
}
