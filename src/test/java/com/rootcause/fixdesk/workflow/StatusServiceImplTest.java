package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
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
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The ticket lifecycle with mocked DAOs and the real view and work rules. */
class StatusServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final long INCIDENT_ID = 3;
    private static final String TITLE = "Projector will not turn on";
    private static final String DESCRIPTION = "The ceiling projector shows no light at all.";
    private static final String NOTE = "Replaced the lamp and tested the picture.";
    private static final String REASON = "The picture went dark again after ten minutes.";
    private static final String COMMENT = "Quick and friendly, thank you.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser OTHER_USER = new SessionUser(11, "Daniel", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final StatusDao statusDao = mock(StatusDao.class);
    private final StatusHistoryDao historyDao = mock(StatusHistoryDao.class);
    private final IncidentDao incidentDao = mock(IncidentDao.class);
    private final DutyService duty = mock(DutyService.class);
    private final UserDao userDao = mock(UserDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final StatusServiceImpl service = new StatusServiceImpl(ticketDao, statusDao, historyDao, incidentDao,
            new OwnershipChecker(), new WorkRules(), duty, userDao, audit, events);

    // ---- fixtures ----

    /** Ticket 7, reported by user 10, priority still PENDING. */
    private static Ticket ticket(TicketStatus status, Long assigneeId, Long incidentId, Integer rating,
                                 String resolutionNote) {
        return new Ticket(TICKET_ID, TITLE, DESCRIPTION, 2, 4, incidentId, OWNER.id(), assigneeId, status.name(),
                "PENDING", null, null, "NONE", false, true, resolutionNote, rating, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", assigneeId == null ? null : "Farid");
    }

    private static Ticket ticket(TicketStatus status, Long assigneeId) {
        return ticket(status, assigneeId, null, null, null);
    }

    /** Assigned to technician 20 unless it is OPEN, as a ticket normally is. */
    private static Ticket ticket(TicketStatus status) {
        return ticket(status, status == TicketStatus.OPEN ? null : (Long) TECH.id());
    }

    private void stored(Ticket ticket) {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
    }

    /** The ticket as loaded first, and as read again after the UPDATE. */
    private void stored(Ticket before, Ticket after) {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(before), Optional.of(after));
    }

    private void everyUpdateMatches(int rows) {
        when(statusDao.startAsTechnician(anyLong(), anyLong())).thenReturn(rows);
        when(statusDao.startAsAdmin(anyLong(), anyLong())).thenReturn(rows);
        when(statusDao.resolveAsAssignee(anyLong(), anyLong(), any())).thenReturn(rows);
        when(statusDao.resolveAsAdmin(anyLong(), any())).thenReturn(rows);
        when(statusDao.closeAsAdmin(anyLong())).thenReturn(rows);
        when(statusDao.confirmByOwner(anyLong(), anyLong())).thenReturn(rows);
        when(statusDao.reopenByOwner(anyLong(), anyLong())).thenReturn(rows);
        when(statusDao.rateByOwner(anyLong(), anyLong(), anyInt(), any())).thenReturn(rows);
    }

    private void noUpdateRan() {
        verify(statusDao, never()).startAsTechnician(anyLong(), anyLong());
        verify(statusDao, never()).startAsAdmin(anyLong(), anyLong());
        verify(statusDao, never()).resolveAsAssignee(anyLong(), anyLong(), any());
        verify(statusDao, never()).resolveAsAdmin(anyLong(), any());
        verify(statusDao, never()).closeAsAdmin(anyLong());
        verify(statusDao, never()).confirmByOwner(anyLong(), anyLong());
        verify(statusDao, never()).reopenByOwner(anyLong(), anyLong());
        verify(statusDao, never()).rateByOwner(anyLong(), anyLong(), anyInt(), any());
    }

    /** No history row, no event and no duty change. */
    private void nothingFollowed() {
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
        verifyNoInteractions(events);
        verifyNoInteractions(duty);
    }

    private void nothingWasAudited() {
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    private void onlyTheDenialWasAudited(SessionUser who, String attempt) {
        verify(audit).log(who.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, attempt, IP);
        verifyNoMoreInteractions(audit);
    }

    // ---- start: OPEN to IN_PROGRESS ----

    @Test
    void aTechnicianStartsAnOpenUnassignedTicketAndBecomesItsAssignee() {
        stored(ticket(TicketStatus.OPEN), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(1);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        verify(statusDao).startAsTechnician(TICKET_ID, TECH.id());
        verify(statusDao, never()).startAsAdmin(anyLong(), anyLong());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "OPEN", "IN_PROGRESS", TECH.id(), null);
        verify(audit).log(20L, "TICKET_STARTED", "TICKET", TICKET_ID, "assignee 20", IP);
        verifyNoMoreInteractions(audit);
        verify(duty).markBusyForWork(20L, 20L, TICKET_ID, IP);
        verifyNoMoreInteractions(duty);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", TECH.id()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void aTechnicianStartsAnOpenTicketThatAnAdminAssignedToThem() {
        stored(ticket(TicketStatus.OPEN, TECH.id()), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(1);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        verify(statusDao).startAsTechnician(TICKET_ID, TECH.id());
        verify(duty).markBusyForWork(20L, 20L, TICKET_ID, IP);
    }

    @Test
    void anAdminWhoStartsAnUnassignedTicketBecomesItsAssignee() {
        stored(ticket(TicketStatus.OPEN), ticket(TicketStatus.IN_PROGRESS, ADMIN.id()));
        when(statusDao.startAsAdmin(TICKET_ID, ADMIN.id())).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        verify(statusDao).startAsAdmin(TICKET_ID, ADMIN.id());
        verify(statusDao, never()).startAsTechnician(anyLong(), anyLong());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "OPEN", "IN_PROGRESS", ADMIN.id(), null);
        verify(audit).log(1L, "TICKET_STARTED", "TICKET", TICKET_ID, "assignee 1", IP);
        verify(duty).markBusyForWork(1L, 1L, TICKET_ID, IP);
    }

    @Test
    void anAdminWhoStartsAnAssignedTicketKeepsItsTechnicianWhoBecomesBusy() {
        stored(ticket(TicketStatus.OPEN, TECH.id()), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsAdmin(TICKET_ID, ADMIN.id())).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        // The assignee is read again after the UPDATE: the technician, not the admin who clicked.
        verify(audit).log(1L, "TICKET_STARTED", "TICKET", TICKET_ID, "assignee 20", IP);
        verify(duty).markBusyForWork(20L, 1L, TICKET_ID, IP);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", ADMIN.id()));
    }

    @Test
    void aTechnicianCannotStartATicketAssignedToAnotherTechnician() {
        stored(ticket(TicketStatus.OPEN, TECH.id()));

        assertThatThrownBy(() -> service.changeStatus(OTHER_TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_TECH, "start");
        noUpdateRan();
        nothingFollowed();
    }

    @Test
    void aUserCannotStartATicketNotEvenTheirOwn() {
        stored(ticket(TicketStatus.OPEN));

        assertThatThrownBy(() -> service.changeStatus(OWNER, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .as("the reporter may see the ticket but does not work on it").isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.changeStatus(OTHER_USER, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(ForbiddenException.class);

        verify(audit).log(10L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "start", IP);
        verify(audit).log(11L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "start", IP);
        noUpdateRan();
        nothingFollowed();
    }

    @Test
    void aStartThatLosesTheRaceWritesNoHistoryNoAuditAndNoEvent() {
        // Another technician took the ticket between loading it and the UPDATE.
        stored(ticket(TicketStatus.OPEN));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(0);

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessageContaining("changed just now");

        nothingWasAudited();
        nothingFollowed();
    }

    @ParameterizedTest
    @CsvSource({
            "IN_PROGRESS, This change is not allowed for an In progress ticket.",
            "RESOLVED,    This change is not allowed for a Resolved ticket.",
            "CLOSED,      This change is not allowed for a Closed ticket.",
            "CANCELLED,   This change is not allowed for a Cancelled ticket.",
    })
    void onlyAnOpenTicketCanBeStarted(TicketStatus from, String message) {
        stored(ticket(from));

        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessage(message);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void theAssignedTechnicianCannotPutAResolvedTicketBackInProgressOnlyTheReporterReopens() {
        stored(ticket(TicketStatus.RESOLVED));

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(TicketStateException.class);

        noUpdateRan();
        nothingFollowed();
    }

    // ---- resolve: IN_PROGRESS to RESOLVED ----

    @Test
    void theAssigneeResolvesWithANoteAndGoesBackOnDutyWhenNothingElseIsInProgress() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(1);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(0);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, "  " + NOTE + "\n", IP);

        verify(statusDao).resolveAsAssignee(TICKET_ID, TECH.id(), NOTE);
        verify(statusDao, never()).resolveAsAdmin(anyLong(), any());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "IN_PROGRESS", "RESOLVED", TECH.id(), NOTE);
        verify(audit).log(20L, "TICKET_RESOLVED", "TICKET", TICKET_ID, "from IN_PROGRESS", IP);
        verifyNoMoreInteractions(audit);
        verify(duty).releaseAfterWork(20L, 20L, TICKET_ID, IP);
        verifyNoMoreInteractions(duty);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "IN_PROGRESS", "RESOLVED", TECH.id()));
        verifyNoMoreInteractions(events);
    }

    @Test
    void aTechnicianWithAnotherTicketInProgressStaysBusy() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(1);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(1);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP);

        verify(statusDao).countInProgressByAssignee(TECH.id());
        verifyNoInteractions(duty);
    }

    @Test
    void anAdminResolvesAnyTicketInProgressAndItsTechnicianIsReleased() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        when(statusDao.resolveAsAdmin(TICKET_ID, NOTE)).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP);

        verify(statusDao).resolveAsAdmin(TICKET_ID, NOTE);
        verify(statusDao, never()).resolveAsAssignee(anyLong(), anyLong(), any());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "IN_PROGRESS", "RESOLVED", ADMIN.id(), NOTE);
        verify(audit).log(1L, "TICKET_RESOLVED", "TICKET", TICKET_ID, "from IN_PROGRESS", IP);
        // The technician who was working on it, not the admin who resolved it.
        verify(duty).releaseAfterWork(20L, 1L, TICKET_ID, IP);
    }

    @Test
    void aTechnicianWhoIsNotTheAssigneeCannotResolve() {
        stored(ticket(TicketStatus.IN_PROGRESS));

        assertThatThrownBy(() -> service.changeStatus(OTHER_TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_TECH, "resolve");
        noUpdateRan();
        nothingFollowed();
    }

    @Test
    void aTechnicianCannotResolveAFreeTicketWithoutStartingIt() {
        // They may see it in the shared queue, but it is nobody's work yet.
        stored(ticket(TicketStatus.OPEN));

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(TECH, "resolve");
        noUpdateRan();
    }

    @Test
    void theReporterCannotResolveTheirOwnTicket() {
        stored(ticket(TicketStatus.IN_PROGRESS));

        assertThatThrownBy(() -> service.changeStatus(OWNER, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OWNER, "resolve");
        noUpdateRan();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "RESOLVED", "CLOSED", "CANCELLED"})
    void onlyATicketInProgressCanBeResolved(TicketStatus from) {
        stored(ticket(from));

        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP))
                .isInstanceOf(TicketStateException.class).hasMessageStartingWith("This change is not allowed for");

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "    ", "ok", "abcd", "  abcd  "})
    void aResolveWithoutANoteOfAtLeastFiveCharactersIsRefused(String note) {
        stored(ticket(TicketStatus.IN_PROGRESS));

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, note, IP))
                .isInstanceOf(IllegalArgumentException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aResolveWithNoNoteAtAllOrANoteLongerThanTheHistoryColumnIsRefused() {
        stored(ticket(TicketStatus.IN_PROGRESS));

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, null, IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, "x".repeat(501), IP))
                .isInstanceOf(IllegalArgumentException.class);

        noUpdateRan();
        nothingFollowed();
    }

    @Test
    void aNoteOfExactlyFiveOrFiveHundredCharactersIsAccepted() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        everyUpdateMatches(1);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, "Fixed", IP);
        service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, "x".repeat(500), IP);

        verify(statusDao).resolveAsAssignee(TICKET_ID, TECH.id(), "Fixed");
        verify(statusDao).resolveAsAssignee(TICKET_ID, TECH.id(), "x".repeat(500));
    }

    @Test
    void aResolveThatLosesTheRaceWritesNothingElse() {
        // The reporter cancelled the ticket between loading it and the UPDATE.
        stored(ticket(TicketStatus.IN_PROGRESS));
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(0);

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP))
                .isInstanceOf(TicketStateException.class).hasMessageContaining("changed just now");

        verify(statusDao, never()).countInProgressByAssignee(anyLong());
        nothingWasAudited();
        nothingFollowed();
    }

    // ---- close: RESOLVED to CLOSED by an admin ----

    @Test
    void anAdminClosesAResolvedTicketWithOrWithoutANote() {
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.closeAsAdmin(TICKET_ID)).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, null, IP);
        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, "   ", IP);
        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, " No answer from the reporter. ", IP);

        verify(ticketDao, org.mockito.Mockito.times(2))
                .insertStatusHistory(TICKET_ID, "RESOLVED", "CLOSED", ADMIN.id(), null);
        verify(ticketDao).insertStatusHistory(TICKET_ID, "RESOLVED", "CLOSED", ADMIN.id(),
                "No answer from the reporter.");
        verify(audit, org.mockito.Mockito.times(3)).log(1L, "TICKET_CLOSED", "TICKET", TICKET_ID, null, IP);
        verify(events, org.mockito.Mockito.times(3))
                .publishEvent(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED", ADMIN.id()));
        verifyNoInteractions(duty);
    }

    @Test
    void aTechnicianCannotCloseATicketNotEvenTheirOwn() {
        stored(ticket(TicketStatus.RESOLVED));

        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.CLOSED, null, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(TECH, "close");
        noUpdateRan();
        nothingFollowed();
    }

    @Test
    void theReporterDoesNotCloseThroughTheStaffRoute() {
        stored(ticket(TicketStatus.RESOLVED));

        assertThatThrownBy(() -> service.changeStatus(OWNER, TICKET_ID, TicketStatus.CLOSED, null, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OWNER, "close");
        noUpdateRan();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS", "CLOSED", "CANCELLED"})
    void onlyAResolvedTicketCanBeClosed(TicketStatus from) {
        stored(ticket(from));

        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, null, IP))
                .isInstanceOf(TicketStateException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aCloseThatLosesTheRaceOrCarriesATooLongNoteWritesNothing() {
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.closeAsAdmin(TICKET_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessageContaining("changed just now");
        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, "x".repeat(501), IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasAudited();
        nothingFollowed();
    }

    // ---- anything else is refused ----

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "CANCELLED"})
    void noStaffMemberEverSetsATicketToOpenOrCancelled(TicketStatus to) {
        for (TicketStatus from : TicketStatus.values()) {
            stored(ticket(from));
            assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, to, NOTE, IP))
                    .as(from + " to " + to).isInstanceOf(TicketStateException.class);
        }
        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, null, NOTE, IP))
                .isInstanceOf(TicketStateException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aChangeToAnUnknownStatusOnSomeoneElsesTicketIsStillA403() {
        stored(ticket(TicketStatus.IN_PROGRESS));

        assertThatThrownBy(() -> service.changeStatus(OTHER_TECH, TICKET_ID, TicketStatus.OPEN, null, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_TECH, "status");
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"CLOSED", "CANCELLED"})
    void nothingMovesATicketOutOfAFinalStatus(TicketStatus last) {
        stored(ticket(last));
        everyUpdateMatches(1);

        for (TicketStatus to : TicketStatus.values()) {
            assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, to, NOTE, IP))
                    .as(last + " to " + to).isInstanceOf(TicketStateException.class);
        }
        assertThatThrownBy(() -> service.confirm(OWNER, TICKET_ID, IP)).isInstanceOf(TicketStateException.class);
        assertThatThrownBy(() -> service.reopen(OWNER, TICKET_ID, REASON, IP))
                .isInstanceOf(TicketStateException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aMissingTicketIsNotFoundForEveryAction() {
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.changeStatus(ADMIN, 99, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.confirm(OWNER, 99, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.reopen(OWNER, 99, REASON, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.rate(OWNER, 99, 5, null, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.panel(OWNER, 99, IP)).isInstanceOf(NotFoundException.class);

        nothingWasAudited();
        noUpdateRan();
    }

    // ---- confirm: RESOLVED to CLOSED by the reporter ----

    @Test
    void theReporterConfirmsAResolvedTicket() {
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.confirmByOwner(TICKET_ID, OWNER.id())).thenReturn(1);

        service.confirm(OWNER, TICKET_ID, IP);

        verify(statusDao).confirmByOwner(TICKET_ID, OWNER.id());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "RESOLVED", "CLOSED", OWNER.id(),
                "Confirmed by the reporter");
        verify(audit).log(10L, "TICKET_CONFIRMED", "TICKET", TICKET_ID, null, IP);
        verifyNoMoreInteractions(audit);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED", OWNER.id()));
        verifyNoInteractions(duty);
    }

    @Test
    void onlyTheReporterConfirmsNotAnotherUserTheAssigneeOrAnAdmin() {
        stored(ticket(TicketStatus.RESOLVED));

        for (SessionUser other : List.of(OTHER_USER, TECH, OTHER_TECH, ADMIN)) {
            assertThatThrownBy(() -> service.confirm(other, TICKET_ID, IP))
                    .as(other.name()).isInstanceOf(ForbiddenException.class);
            verify(audit).log(other.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "confirm", IP);
        }
        noUpdateRan();
        nothingFollowed();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS", "CLOSED", "CANCELLED"})
    void onlyAResolvedTicketCanBeConfirmed(TicketStatus from) {
        stored(ticket(from));

        assertThatThrownBy(() -> service.confirm(OWNER, TICKET_ID, IP)).isInstanceOf(TicketStateException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aConfirmThatLosesTheRaceWritesNothingElse() {
        // An admin closed the ticket in the same moment.
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.confirmByOwner(TICKET_ID, OWNER.id())).thenReturn(0);

        assertThatThrownBy(() -> service.confirm(OWNER, TICKET_ID, IP))
                .isInstanceOf(TicketStateException.class).hasMessageContaining("changed just now");

        nothingWasAudited();
        nothingFollowed();
    }

    // ---- reopen: RESOLVED back to IN_PROGRESS by the reporter ----

    @Test
    void theReporterReopensWithAReasonAndTheTechnicianHasWorkAgain() {
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.reopenByOwner(TICKET_ID, OWNER.id())).thenReturn(1);

        service.reopen(OWNER, TICKET_ID, "  " + REASON + "  ", IP);

        verify(statusDao).reopenByOwner(TICKET_ID, OWNER.id());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "RESOLVED", "IN_PROGRESS", OWNER.id(), REASON);
        verify(audit).log(10L, "TICKET_REOPENED", "TICKET", TICKET_ID, null, IP);
        verifyNoMoreInteractions(audit);
        verify(duty).markBusyForWork(20L, 10L, TICKET_ID, IP);
        verifyNoMoreInteractions(duty);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "IN_PROGRESS", OWNER.id()));
    }

    @Test
    void aReopenedTicketWithNoAssigneeMakesNobodyBusy() {
        stored(ticket(TicketStatus.RESOLVED, null));
        when(statusDao.reopenByOwner(TICKET_ID, OWNER.id())).thenReturn(1);

        service.reopen(OWNER, TICKET_ID, REASON, IP);

        verifyNoInteractions(duty);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "IN_PROGRESS", OWNER.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "no", "abcd"})
    void aReopenWithoutAReasonOfAtLeastFiveCharactersIsRefused(String reason) {
        stored(ticket(TicketStatus.RESOLVED));

        assertThatThrownBy(() -> service.reopen(OWNER, TICKET_ID, reason, IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.reopen(OWNER, TICKET_ID, null, IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.reopen(OWNER, TICKET_ID, "x".repeat(501), IP))
                .isInstanceOf(IllegalArgumentException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void onlyTheReporterReopens() {
        stored(ticket(TicketStatus.RESOLVED));

        for (SessionUser other : List.of(OTHER_USER, TECH, ADMIN)) {
            assertThatThrownBy(() -> service.reopen(other, TICKET_ID, REASON, IP))
                    .as(other.name()).isInstanceOf(ForbiddenException.class);
            verify(audit).log(other.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "reopen", IP);
        }
        noUpdateRan();
        nothingFollowed();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS", "CLOSED", "CANCELLED"})
    void onlyAResolvedTicketCanBeReopened(TicketStatus from) {
        stored(ticket(from));

        assertThatThrownBy(() -> service.reopen(OWNER, TICKET_ID, REASON, IP))
                .isInstanceOf(TicketStateException.class);

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aReopenThatLosesTheRaceWritesNothingElse() {
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.reopenByOwner(TICKET_ID, OWNER.id())).thenReturn(0);

        assertThatThrownBy(() -> service.reopen(OWNER, TICKET_ID, REASON, IP))
                .isInstanceOf(TicketStateException.class).hasMessageContaining("changed just now");

        nothingWasAudited();
        nothingFollowed();
    }

    // ---- rate: once, by the reporter, after CLOSED ----

    @Test
    void theReporterRatesAClosedTicketOnceWithoutAHistoryRowOrAnEvent() {
        stored(ticket(TicketStatus.CLOSED));
        when(statusDao.rateByOwner(TICKET_ID, OWNER.id(), 4, COMMENT)).thenReturn(1);

        service.rate(OWNER, TICKET_ID, 4, " " + COMMENT + " ", IP);

        verify(statusDao).rateByOwner(TICKET_ID, OWNER.id(), 4, COMMENT);
        verify(audit).log(10L, "TICKET_RATED", "TICKET", TICKET_ID, "rating=4", IP);
        verifyNoMoreInteractions(audit);
        // A rating is not a status change.
        nothingFollowed();
    }

    @Test
    void aRatingWithoutACommentStoresNull() {
        stored(ticket(TicketStatus.CLOSED));
        when(statusDao.rateByOwner(anyLong(), anyLong(), anyInt(), any())).thenReturn(1);

        service.rate(OWNER, TICKET_ID, 1, null, IP);
        service.rate(OWNER, TICKET_ID, 5, "   ", IP);

        verify(statusDao).rateByOwner(TICKET_ID, OWNER.id(), 1, null);
        verify(statusDao).rateByOwner(TICKET_ID, OWNER.id(), 5, null);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 6, -1, 100})
    void aRatingOutsideOneToFiveIsRefused(int rating) {
        stored(ticket(TicketStatus.CLOSED));

        assertThatThrownBy(() -> service.rate(OWNER, TICKET_ID, rating, null, IP))
                .isInstanceOf(IllegalArgumentException.class);

        noUpdateRan();
        nothingWasAudited();
    }

    @Test
    void aRatingCommentLongerThanItsColumnIsRefused() {
        stored(ticket(TicketStatus.CLOSED));

        assertThatThrownBy(() -> service.rate(OWNER, TICKET_ID, 3, "x".repeat(501), IP))
                .isInstanceOf(IllegalArgumentException.class);

        noUpdateRan();
    }

    @Test
    void aTicketThatAlreadyHasARatingCannotBeRatedAgain() {
        stored(ticket(TicketStatus.CLOSED, TECH.id(), null, 4, NOTE));

        assertThatThrownBy(() -> service.rate(OWNER, TICKET_ID, 1, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This ticket has already been rated.");

        noUpdateRan();
        nothingWasAudited();
    }

    @Test
    void aSecondRatingInTheSameMomentMatchesNoRowAndIsNotAudited() {
        // Two tabs: both loaded the ticket unrated, only the first UPDATE finds rating IS NULL.
        stored(ticket(TicketStatus.CLOSED));
        when(statusDao.rateByOwner(TICKET_ID, OWNER.id(), 2, null)).thenReturn(0);

        assertThatThrownBy(() -> service.rate(OWNER, TICKET_ID, 2, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This ticket has already been rated.");

        nothingWasAudited();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS", "RESOLVED", "CANCELLED"})
    void onlyAClosedTicketCanBeRated(TicketStatus from) {
        stored(ticket(from));

        assertThatThrownBy(() -> service.rate(OWNER, TICKET_ID, 5, null, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("A ticket can be rated once it is closed.");

        noUpdateRan();
        nothingWasAudited();
    }

    @Test
    void onlyTheReporterRates() {
        stored(ticket(TicketStatus.CLOSED));

        for (SessionUser other : List.of(OTHER_USER, TECH, ADMIN)) {
            assertThatThrownBy(() -> service.rate(other, TICKET_ID, 5, null, IP))
                    .as(other.name()).isInstanceOf(ForbiddenException.class);
            verify(audit).log(other.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "rate", IP);
        }
        noUpdateRan();
    }

    // ---- after a cancel by the reporter ----

    @Test
    void afterACancelOfATicketInProgressTheTechnicianWithNothingLeftGoesBackOnDuty() {
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(0);

        service.releaseAfterCancel(TICKET_ID, "IN_PROGRESS", TECH.id());

        // The system acts here: no actor and no address.
        verify(duty).releaseAfterWork(20L, null, TICKET_ID, null);
        verifyNoInteractions(ticketDao, audit, events);
    }

    @Test
    void afterACancelATechnicianWithAnotherTicketInProgressStaysBusy() {
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(2);

        service.releaseAfterCancel(TICKET_ID, "IN_PROGRESS", TECH.id());

        verifyNoInteractions(duty);
    }

    @Test
    void aCancelOfAnOpenTicketOrOfOneWithNoAssigneeReleasesNobody() {
        service.releaseAfterCancel(TICKET_ID, "OPEN", TECH.id());
        service.releaseAfterCancel(TICKET_ID, "IN_PROGRESS", null);
        service.releaseAfterCancel(TICKET_ID, null, TECH.id());

        verifyNoInteractions(statusDao, duty);
    }

    @Test
    void theReleaseAfterACancelRunsInATransactionOfItsOwn() throws Exception {
        Transactional transactional = StatusServiceImpl.class
                .getMethod("releaseAfterCancel", long.class, String.class, Long.class)
                .getAnnotation(Transactional.class);

        // It runs after the cancel has committed, so there is no transaction left to join.
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }

    // ---- the lock on the staff member whose work starts or ends ----

    @Test
    void aStartLocksTheTechnicianBeforeTheTicketIsChanged() {
        stored(ticket(TicketStatus.OPEN), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(1);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        InOrder order = inOrder(userDao, statusDao, duty);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusDao).startAsTechnician(TICKET_ID, TECH.id());
        order.verify(duty).markBusyForWork(20L, 20L, TICKET_ID, IP);
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void anAdminWhoStartsAnAssignedTicketLocksItsTechnicianAndNotThemselves() {
        stored(ticket(TicketStatus.OPEN, TECH.id()), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsAdmin(TICKET_ID, ADMIN.id())).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        InOrder order = inOrder(userDao, statusDao);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusDao).startAsAdmin(TICKET_ID, ADMIN.id());
        // The one who becomes busy, and nobody else.
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void anAdminWhoStartsAFreeTicketLocksTheirOwnRow() {
        stored(ticket(TicketStatus.OPEN), ticket(TicketStatus.IN_PROGRESS, ADMIN.id()));
        when(statusDao.startAsAdmin(TICKET_ID, ADMIN.id())).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);

        InOrder order = inOrder(userDao, statusDao);
        order.verify(userDao).lockById(ADMIN.id());
        order.verify(statusDao).startAsAdmin(TICKET_ID, ADMIN.id());
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void aStartByAnAdminIsUndoneWhenTheTicketWentToAnotherTechnicianInTheMeantime() {
        // Free when it was loaded, so the admin locked their own row; assigned to technician 20 before
        // the UPDATE, which keeps that assignee. The row of technician 20 is not locked.
        stored(ticket(TicketStatus.OPEN), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsAdmin(TICKET_ID, ADMIN.id())).thenReturn(1);

        assertThatThrownBy(() -> service.changeStatus(ADMIN, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("This ticket changed just now and was not updated. Check its status and try again.");

        // The exception rolls the UPDATE back; nothing may follow it.
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void aStartThatIsRefusedLocksNobody() {
        stored(ticket(TicketStatus.OPEN, OTHER_TECH.id()));
        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(ForbiddenException.class);

        stored(ticket(TicketStatus.IN_PROGRESS));
        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(TicketStateException.class);

        verifyNoInteractions(userDao);
    }

    @Test
    void aResolveLocksTheAssigneeBeforeTheTicketIsChangedAndBeforeTheirTicketsAreCounted() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(1);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(0);

        service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP);

        InOrder order = inOrder(userDao, statusDao, duty);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusDao).resolveAsAssignee(TICKET_ID, TECH.id(), NOTE);
        order.verify(statusDao).countInProgressByAssignee(TECH.id());
        order.verify(duty).releaseAfterWork(20L, 20L, TICKET_ID, IP);
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void anAdminWhoResolvesLocksTheTechnicianOfTheTicketBeforeTheCount() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        when(statusDao.resolveAsAdmin(TICKET_ID, NOTE)).thenReturn(1);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(1);

        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP);

        InOrder order = inOrder(userDao, statusDao);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusDao).resolveAsAdmin(TICKET_ID, NOTE);
        order.verify(statusDao).countInProgressByAssignee(TECH.id());
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void aResolveThatIsRefusedLocksNobody() {
        stored(ticket(TicketStatus.IN_PROGRESS));
        assertThatThrownBy(() -> service.changeStatus(OTHER_TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, "no", IP))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(userDao);
    }

    @Test
    void aReopenLocksTheTechnicianBeforeTheTicketIsChanged() {
        stored(ticket(TicketStatus.RESOLVED));
        when(statusDao.reopenByOwner(TICKET_ID, OWNER.id())).thenReturn(1);

        service.reopen(OWNER, TICKET_ID, REASON, IP);

        InOrder order = inOrder(userDao, statusDao, duty);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusDao).reopenByOwner(TICKET_ID, OWNER.id());
        order.verify(duty).markBusyForWork(20L, OWNER.id(), TICKET_ID, IP);
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void afterACancelTheTechnicianIsLockedBeforeTheirTicketsAreCounted() {
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(0);

        service.releaseAfterCancel(TICKET_ID, "IN_PROGRESS", TECH.id());

        InOrder order = inOrder(userDao, statusDao, duty);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusDao).countInProgressByAssignee(TECH.id());
        order.verify(duty).releaseAfterWork(20L, null, TICKET_ID, null);
    }

    @Test
    void aCancelThatReleasesNobodyLocksNobody() {
        service.releaseAfterCancel(TICKET_ID, "OPEN", TECH.id());
        service.releaseAfterCancel(TICKET_ID, "IN_PROGRESS", null);

        verifyNoInteractions(userDao);
    }

    @Test
    void aCloseAConfirmAndARatingChangeNoDutyStatusAndLockNobody() {
        everyUpdateMatches(1);

        stored(ticket(TicketStatus.RESOLVED));
        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, null, IP);
        service.confirm(OWNER, TICKET_ID, IP);
        stored(ticket(TicketStatus.CLOSED));
        service.rate(OWNER, TICKET_ID, 5, null, IP);

        verifyNoInteractions(userDao, duty);
        verify(statusDao, never()).countInProgressByAssignee(anyLong());
    }

    // ---- for an incident that is being resolved ----

    private static Ticket linked(TicketStatus status, Long assigneeId) {
        return ticket(status, assigneeId, INCIDENT_ID, null, null);
    }

    @Test
    void forAnIncidentAnOpenTicketIsStartedAndResolvedWithBothHistoryRows() {
        stored(linked(TicketStatus.OPEN, null), linked(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(1);
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(1);

        assertThat(service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP)).isTrue();

        verify(ticketDao).insertStatusHistory(TICKET_ID, "OPEN", "IN_PROGRESS", TECH.id(), "Started for incident 3");
        verify(ticketDao).insertStatusHistory(TICKET_ID, "IN_PROGRESS", "RESOLVED", TECH.id(), NOTE);
        verify(audit).log(20L, "TICKET_STARTED", "TICKET", TICKET_ID, "assignee 20", IP);
        verify(audit).log(20L, "TICKET_RESOLVED", "TICKET", TICKET_ID, "from IN_PROGRESS", IP);
        verifyNoMoreInteractions(audit);
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", TECH.id()));
        verify(events).publishEvent(new TicketStatusChangedEvent(TICKET_ID, "IN_PROGRESS", "RESOLVED", TECH.id()));
        // The incident service settles the duty status once, at the end.
        verifyNoInteractions(duty);
        verify(statusDao, never()).countInProgressByAssignee(anyLong());
    }

    @Test
    void forAnIncidentATicketAlreadyInProgressIsOnlyResolved() {
        stored(linked(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(1);

        assertThat(service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP)).isTrue();

        verify(statusDao, never()).startAsTechnician(anyLong(), anyLong());
        verify(ticketDao).insertStatusHistory(TICKET_ID, "IN_PROGRESS", "RESOLVED", TECH.id(), NOTE);
        verify(audit).log(20L, "TICKET_RESOLVED", "TICKET", TICKET_ID, "from IN_PROGRESS", IP);
        verifyNoMoreInteractions(audit);
        verifyNoInteractions(duty);
    }

    @Test
    void forAnIncidentAnAdminResolvesATicketOfAnyTechnician() {
        stored(linked(TicketStatus.OPEN, TECH.id()), linked(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsAdmin(TICKET_ID, ADMIN.id())).thenReturn(1);
        when(statusDao.resolveAsAdmin(TICKET_ID, NOTE)).thenReturn(1);

        assertThat(service.resolveForIncident(ADMIN, TICKET_ID, INCIDENT_ID, NOTE, IP)).isTrue();

        verify(statusDao).startAsAdmin(TICKET_ID, ADMIN.id());
        verify(statusDao).resolveAsAdmin(TICKET_ID, NOTE);
        verify(audit).log(1L, "TICKET_STARTED", "TICKET", TICKET_ID, "assignee 20", IP);
    }

    @Test
    void forAnIncidentATicketTheTechnicianCannotWorkOnIsSkippedWithoutAnyWrite() {
        stored(linked(TicketStatus.IN_PROGRESS, OTHER_TECH.id()));
        assertThat(service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        stored(linked(TicketStatus.OPEN, OTHER_TECH.id()));
        assertThat(service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        stored(linked(TicketStatus.OPEN, null));
        assertThat(service.resolveForIncident(OWNER, TICKET_ID, INCIDENT_ID, NOTE, IP))
                .as("a user never works on a ticket").isFalse();

        noUpdateRan();
        // Skipped, not refused: nobody asked for this one ticket.
        nothingWasAudited();
        nothingFollowed();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"RESOLVED", "CLOSED", "CANCELLED"})
    void forAnIncidentATicketThatIsNeitherOpenNorInProgressIsSkipped(TicketStatus status) {
        stored(linked(status, TECH.id()));

        assertThat(service.resolveForIncident(ADMIN, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void forAnIncidentATicketOfAnotherIncidentOrOfNoneOrAMissingOneIsSkipped() {
        stored(ticket(TicketStatus.OPEN, null, 4L, null, null));
        assertThat(service.resolveForIncident(ADMIN, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        stored(ticket(TicketStatus.OPEN));
        assertThat(service.resolveForIncident(ADMIN, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        when(ticketDao.findById(99)).thenReturn(Optional.empty());
        assertThat(service.resolveForIncident(ADMIN, 99, INCIDENT_ID, NOTE, IP)).isFalse();

        noUpdateRan();
        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void forAnIncidentAStartOrAResolveThatMatchesNoRowIsSkippedWithoutHistoryOrAudit() {
        stored(linked(TicketStatus.OPEN, null));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(0);
        assertThat(service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        stored(linked(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(0);
        assertThat(service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP)).isFalse();

        nothingWasAudited();
        nothingFollowed();
    }

    @Test
    void forAnIncidentATicketThatWasStartedButCannotBeResolvedStopsEverything() {
        // Cannot happen while the row is locked by the start; if it does, the whole transaction rolls back.
        stored(linked(TicketStatus.OPEN, null), linked(TicketStatus.IN_PROGRESS, TECH.id()));
        when(statusDao.startAsTechnician(TICKET_ID, TECH.id())).thenReturn(1);
        when(statusDao.resolveAsAssignee(TICKET_ID, TECH.id(), NOTE)).thenReturn(0);

        // An exception with a message for the page, so the controller can show it instead of the error page.
        assertThatThrownBy(() -> service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("The tickets changed while resolving. Nothing was changed; please try again.");

        verify(ticketDao, never()).insertStatusHistory(anyLong(), eq("IN_PROGRESS"), eq("RESOLVED"), anyLong(), any());
        verify(audit, never()).log(any(), eq("TICKET_RESOLVED"), any(), any(), any(), any());
    }

    @Test
    void theExceptionForTicketsThatChangedWhileResolvingStillRollsTheTransactionBack() throws Exception {
        Transactional transactional = StatusServiceImpl.class
                .getMethod("resolveForIncident", SessionUser.class, long.class, long.class, String.class, String.class)
                .getAnnotation(Transactional.class);

        // Only an audited refusal is kept. Every other unchecked exception undoes the whole transaction,
        // also the one of the incident service that this method joins.
        assertThat(transactional.noRollbackFor()).containsExactly(ForbiddenException.class);
        assertThat(transactional.noRollbackForClassName()).isEmpty();
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRED);
        assertThat(RuntimeException.class).isAssignableFrom(TicketStateException.class);
        assertThat(ForbiddenException.class.isAssignableFrom(TicketStateException.class)).isFalse();
    }

    @Test
    void forAnIncidentANoteOfTheWrongLengthIsRefusedBeforeAnythingIsRead() {
        assertThatThrownBy(() -> service.resolveForIncident(ADMIN, TICKET_ID, INCIDENT_ID, "no", IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.resolveForIncident(ADMIN, TICKET_ID, INCIDENT_ID, null, IP))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(ticketDao, statusDao, audit, events, duty);
    }

    // ---- the ticket page ----

    private TicketWorkflowView panelFor(SessionUser viewer, Ticket ticket) {
        stored(ticket);
        return service.panel(viewer, TICKET_ID, IP);
    }

    @ParameterizedTest
    @CsvSource({
            // viewer, status,      start, resolve, close, confirm, reopen, rate
            "TECH,   OPEN,          true,  false, false, false, false, false",
            "ADMIN,  OPEN,          true,  false, false, false, false, false",
            "OWNER,  OPEN,          false, false, false, false, false, false",
            "TECH,   IN_PROGRESS,   false, true,  false, false, false, false",
            "ADMIN,  IN_PROGRESS,   false, true,  false, false, false, false",
            "OWNER,  IN_PROGRESS,   false, false, false, false, false, false",
            "TECH,   RESOLVED,      false, false, false, false, false, false",
            "ADMIN,  RESOLVED,      false, false, true,  false, false, false",
            "OWNER,  RESOLVED,      false, false, false, true,  true,  false",
            "TECH,   CLOSED,        false, false, false, false, false, false",
            "ADMIN,  CLOSED,        false, false, false, false, false, false",
            "OWNER,  CLOSED,        false, false, false, false, false, true",
            "TECH,   CANCELLED,     false, false, false, false, false, false",
            "ADMIN,  CANCELLED,     false, false, false, false, false, false",
            "OWNER,  CANCELLED,     false, false, false, false, false, false",
    })
    void thePanelOffersOnlyTheActionsThisViewerMayUse(String who, TicketStatus status, boolean start,
                                                      boolean resolve, boolean close, boolean confirm,
                                                      boolean reopen, boolean rate) {
        SessionUser viewer = switch (who) {
            case "TECH" -> TECH;
            case "ADMIN" -> ADMIN;
            default -> OWNER;
        };

        TicketWorkflowView view = panelFor(viewer, ticket(status));

        assertThat(view.ticketId()).isEqualTo(TICKET_ID);
        assertThat(view.status()).isEqualTo(status.name());
        assertThat(view.canStart()).as("start").isEqualTo(start);
        assertThat(view.canResolve()).as("resolve").isEqualTo(resolve);
        assertThat(view.canClose()).as("close").isEqualTo(close);
        assertThat(view.canConfirm()).as("confirm").isEqualTo(confirm);
        assertThat(view.canReopen()).as("reopen").isEqualTo(reopen);
        assertThat(view.canRate()).as("rate").isEqualTo(rate);
        nothingWasAudited();
    }

    @Test
    void anotherTechnicianLookingAtAFreeOpenTicketMayStartIt() {
        assertThat(panelFor(OTHER_TECH, ticket(TicketStatus.OPEN)).canStart()).isTrue();
    }

    @Test
    void aRatedTicketOffersNoRatingFormAndShowsTheRatingWithItsComment() {
        when(statusDao.findRatingComment(TICKET_ID)).thenReturn(COMMENT);

        TicketWorkflowView view = panelFor(OWNER, ticket(TicketStatus.CLOSED, TECH.id(), null, 4, NOTE));

        assertThat(view.canRate()).isFalse();
        assertThat(view.rating()).isEqualTo(4);
        assertThat(view.ratingComment()).isEqualTo(COMMENT);
    }

    @Test
    void theRatingCommentIsOnlyLookedUpForARatedTicket() {
        TicketWorkflowView view = panelFor(OWNER, ticket(TicketStatus.CLOSED, TECH.id(), null, null, NOTE));

        assertThat(view.rating()).isNull();
        assertThat(view.ratingComment()).isNull();
        verify(statusDao, never()).findRatingComment(anyLong());
    }

    @Test
    void theResolutionNoteIsShownWhileResolvedOrClosedAndNotAfterAReopen() {
        assertThat(panelFor(OWNER, ticket(TicketStatus.RESOLVED, TECH.id(), null, null, NOTE)).resolutionNote())
                .isEqualTo(NOTE);
        assertThat(panelFor(OWNER, ticket(TicketStatus.CLOSED, TECH.id(), null, null, NOTE)).resolutionNote())
                .isEqualTo(NOTE);
        // Reopened: the old note stays in the column, but it is not the answer any more.
        assertThat(panelFor(OWNER, ticket(TicketStatus.IN_PROGRESS, TECH.id(), null, null, NOTE)).resolutionNote())
                .isNull();
    }

    @Test
    void theTimelineComesFromTheHistoryOfThisTicket() {
        List<StatusHistoryEntry> rows = List.of(
                new StatusHistoryEntry(null, "OPEN", "Aina", null, CREATED),
                new StatusHistoryEntry("OPEN", "IN_PROGRESS", "Farid", null, CREATED.plusMinutes(5)));
        when(historyDao.findByTicket(TICKET_ID)).thenReturn(rows);

        assertThat(panelFor(OWNER, ticket(TicketStatus.IN_PROGRESS)).timeline()).isEqualTo(rows);
        verify(historyDao).findByTicket(TICKET_ID);
    }

    @Test
    void aTicketLinkedToAnOpenIncidentIsAKnownIssue() {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.of(new Incident(INCIDENT_ID,
                "Wi-Fi down in Computer Lab 2", 2L, "OPEN", TECH.id(), CREATED, null, "Computer Lab 2", "Block A",
                "Farid")));

        TicketWorkflowView view = panelFor(OWNER, linked(TicketStatus.OPEN, null));

        assertThat(view.incidentOrNull()).isEqualTo(new IncidentBadge(INCIDENT_ID, "Wi-Fi down in Computer Lab 2",
                "OPEN"));
        assertThat(view.knownIssue()).isTrue();
    }

    @Test
    void aTicketOfAResolvedIncidentOrOfNoIncidentIsNotAKnownIssue() {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.of(new Incident(INCIDENT_ID,
                "Wi-Fi down in Computer Lab 2", null, "RESOLVED", TECH.id(), CREATED, CREATED, null, null, "Farid")));

        assertThat(panelFor(OWNER, linked(TicketStatus.RESOLVED, TECH.id())).knownIssue()).isFalse();

        TicketWorkflowView unlinked = panelFor(OWNER, ticket(TicketStatus.OPEN));
        assertThat(unlinked.incidentOrNull()).isNull();
        assertThat(unlinked.knownIssue()).isFalse();
    }

    @Test
    void thePanelChecksTheViewRuleItselfAndAuditsARefusedViewer() {
        stored(ticket(TicketStatus.IN_PROGRESS));

        assertThatThrownBy(() -> service.panel(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.panel(OTHER_TECH, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        verify(audit).log(11L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
        verify(audit).log(21L, "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "view", IP);
        verifyNoInteractions(historyDao, incidentDao);
    }

    @Test
    void aReporterWhoIsNoLongerAUserIsOfferedNoButtonTheRoleGuardWouldRefuse() {
        // The account was made a technician after it reported the ticket.
        SessionUser promoted = new SessionUser(OWNER.id(), "Aina", Role.TECHNICIAN);

        TicketWorkflowView view = panelFor(promoted, ticket(TicketStatus.RESOLVED));

        assertThat(view.canConfirm()).isFalse();
        assertThat(view.canReopen()).isFalse();
    }

    // ---- audit detail and transactions ----

    @Test
    void noAuditDetailEverCarriesANoteAReasonACommentOrTicketText() {
        everyUpdateMatches(1);

        stored(ticket(TicketStatus.OPEN), ticket(TicketStatus.IN_PROGRESS, TECH.id()));
        service.changeStatus(TECH, TICKET_ID, TicketStatus.IN_PROGRESS, null, IP);
        stored(ticket(TicketStatus.IN_PROGRESS));
        service.changeStatus(TECH, TICKET_ID, TicketStatus.RESOLVED, NOTE, IP);
        stored(ticket(TicketStatus.RESOLVED));
        service.reopen(OWNER, TICKET_ID, REASON, IP);
        service.confirm(OWNER, TICKET_ID, IP);
        service.changeStatus(ADMIN, TICKET_ID, TicketStatus.CLOSED, NOTE, IP);
        stored(ticket(TicketStatus.CLOSED));
        service.rate(OWNER, TICKET_ID, 5, COMMENT, IP);
        assertThatThrownBy(() -> service.rate(OTHER_USER, TICKET_ID, 5, COMMENT, IP))
                .isInstanceOf(ForbiddenException.class);
        stored(linked(TicketStatus.OPEN, null), linked(TicketStatus.IN_PROGRESS, TECH.id()));
        service.resolveForIncident(TECH, TICKET_ID, INCIDENT_ID, NOTE, IP);

        ArgumentCaptor<String> action = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit, org.mockito.Mockito.atLeast(9))
                .log(any(), action.capture(), eq("TICKET"), eq(TICKET_ID), detail.capture(), eq(IP));
        assertThat(action.getAllValues()).contains("TICKET_STARTED", "TICKET_RESOLVED", "TICKET_REOPENED",
                "TICKET_CONFIRMED", "TICKET_CLOSED", "TICKET_RATED", "TICKET_ACCESS_DENIED");
        assertThat(detail.getAllValues()).allSatisfy(text -> {
            if (text != null) {
                assertThat(text).doesNotContain(NOTE).doesNotContain(REASON).doesNotContain(COMMENT)
                        .doesNotContain(TITLE).doesNotContain(DESCRIPTION).doesNotContain("lamp")
                        .doesNotContain("dark").doesNotContain("friendly").doesNotContain("Projector");
                assertThat(text).matches("assignee \\d+|from IN_PROGRESS|rating=[1-5]|rate");
            }
        });
    }

    @Test
    void everyChangeRunsInATransactionThatKeepsTheAuditOfARefusedAttempt() throws Exception {
        List<Method> changes = List.of(
                StatusServiceImpl.class.getMethod("changeStatus", SessionUser.class, long.class, TicketStatus.class,
                        String.class, String.class),
                StatusServiceImpl.class.getMethod("confirm", SessionUser.class, long.class, String.class),
                StatusServiceImpl.class.getMethod("reopen", SessionUser.class, long.class, String.class,
                        String.class),
                StatusServiceImpl.class.getMethod("rate", SessionUser.class, long.class, int.class, String.class,
                        String.class),
                StatusServiceImpl.class.getMethod("resolveForIncident", SessionUser.class, long.class, long.class,
                        String.class, String.class));

        for (Method change : changes) {
            Transactional transactional = change.getAnnotation(Transactional.class);
            assertThat(transactional).as(change.getName()).isNotNull();
            // A ForbiddenException must not roll back the TICKET_ACCESS_DENIED row written just before it.
            assertThat(transactional.noRollbackFor()).as(change.getName()).containsExactly(ForbiddenException.class);
        }
    }

    @Test
    void theEventCarriesIdsAndStatusNamesOnly() {
        assertThat(TicketStatusChangedEvent.class.getRecordComponents()).extracting(c -> c.getName())
                .containsExactly("ticketId", "fromStatus", "toStatus", "actorId");
    }
}
