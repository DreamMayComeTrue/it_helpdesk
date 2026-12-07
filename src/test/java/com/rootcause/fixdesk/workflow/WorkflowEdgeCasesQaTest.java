package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.LocationDao;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Edge cases of the lifecycle and the incidents that the main tests do not walk:
 * blank notes, duty handling for staff who are not ON_DUTY, incidents with no
 * tickets, duplicate and missing ticket ids, and the suggestion window boundary.
 */
class WorkflowEdgeCasesQaTest {

    private static final String IP = "10.0.0.9";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 7, 9, 0);
    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final StatusDao statusDao = mock(StatusDao.class);
    private final StatusHistoryDao historyDao = mock(StatusHistoryDao.class);
    private final IncidentDao incidentDao = mock(IncidentDao.class);
    private final LocationDao locationDao = mock(LocationDao.class);
    private final DutyService duty = mock(DutyService.class);
    private final UserDao userDao = mock(UserDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final StatusServiceImpl status = new StatusServiceImpl(ticketDao, statusDao, historyDao, incidentDao,
            new OwnershipChecker(), new WorkRules(), duty, userDao, audit, events);
    private final StatusService statusMock = mock(StatusService.class);

    private IncidentServiceImpl incidents(StatusService statusService, int window, int minReports) {
        return new IncidentServiceImpl(incidentDao, ticketDao, locationDao, statusDao, statusService, duty,
                userDao, new OwnershipChecker(), new WorkRules(), audit,
                new IncidentProperties(new IncidentProperties.Suggest(window, minReports)));
    }

    private static Ticket ticket(long id, TicketStatus st, Long assigneeId, Long incidentId) {
        return new Ticket(id, "Title " + id, "Description", 1, 2, incidentId, OWNER.id(), assigneeId, st.name(),
                "HIGH", 70, "RULES", "NONE", false, true, null, null, null, T0, T0, null,
                "Network", "Computer Lab 2", "Block A", "Aina", null);
    }

    private static Incident incident(long id, String st) {
        return new Incident(id, "Wi-Fi outage", 2L, st, 1, T0, null, "Computer Lab 2", "Block A", "Admin");
    }

    private static UnlinkedTicket unlinked(long id, long location, long category, LocalDateTime created) {
        return new UnlinkedTicket(id, "T" + id, "OPEN", null, location, category, created, "Computer Lab 2",
                "Block A", "Network");
    }

    // ---- notes made only of spaces ----

    @ParameterizedTest
    @ValueSource(strings = {"     ", "  abcd  ", "\n\n\n\n\n\n", "\t\t\t\t\t"})
    void aResolveNoteThatIsBlankOrShortAfterTrimmingIsRefusedAndNothingIsWritten(String note) {
        when(ticketDao.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.IN_PROGRESS, TECH.id(), null)));

        assertThatThrownBy(() -> status.changeStatus(TECH, 7, TicketStatus.RESOLVED, note, IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(statusDao, never()).resolveAsAssignee(anyLong(), anyLong(), any());
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
        verifyNoInteractions(duty, events);
    }

    @Test
    void aReopenReasonOfSpacesIsRefused() {
        Ticket resolved = ticket(7, TicketStatus.RESOLVED, TECH.id(), null);
        when(ticketDao.findById(7L)).thenReturn(Optional.of(resolved));

        assertThatThrownBy(() -> status.reopen(OWNER, 7, "          ", IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(statusDao, never()).reopenByOwner(anyLong(), anyLong());
    }

    @Test
    void aBlankClosingNoteIsStoredAsNoNote() {
        when(ticketDao.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.RESOLVED, TECH.id(), null)));
        when(statusDao.closeAsAdmin(7)).thenReturn(1);

        status.changeStatus(ADMIN, 7, TicketStatus.CLOSED, "   ", IP);

        verify(ticketDao).insertStatusHistory(7, "RESOLVED", "CLOSED", ADMIN.id(), null);
    }

    // ---- duty: the DAO guard decides, the service always asks for the assignee ----

    @Test
    void anAdminStartingATicketOfAnotherTechnicianAsksToMarkThatTechnicianBusyNotTheAdmin() {
        Ticket open = ticket(7, TicketStatus.OPEN, TECH.id(), null);
        Ticket started = ticket(7, TicketStatus.IN_PROGRESS, TECH.id(), null);
        when(ticketDao.findById(7L)).thenReturn(Optional.of(open), Optional.of(started));
        when(statusDao.startAsAdmin(7, ADMIN.id())).thenReturn(1);

        status.changeStatus(ADMIN, 7, TicketStatus.IN_PROGRESS, null, IP);

        verify(duty).markBusyForWork(TECH.id(), ADMIN.id(), 7, IP);
        verify(duty, never()).markBusyForWork(eq(ADMIN.id()), any(), anyLong(), any());
    }

    @Test
    void aStartThatFindsNoAssigneeAfterReloadMarksNobodyBusyButIsStillAudited() {
        Ticket open = ticket(7, TicketStatus.OPEN, null, null);
        when(ticketDao.findById(7L)).thenReturn(Optional.of(open), Optional.of(open));
        when(statusDao.startAsTechnician(7, TECH.id())).thenReturn(1);

        status.changeStatus(TECH, 7, TicketStatus.IN_PROGRESS, null, IP);

        verify(audit).log(TECH.id(), "TICKET_STARTED", "TICKET", 7L, "assignee null", IP);
        verifyNoInteractions(duty);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "RESOLVED", "CLOSED", "CANCELLED"})
    void aReleaseAfterACancelFromAnythingButInProgressReleasesNobody(String from) {
        status.releaseAfterCancel(7, from, TECH.id());
        verifyNoInteractions(duty, statusDao);
    }

    @Test
    void aReleaseAfterACancelWithANullFromStatusOrNullAssigneeReleasesNobody() {
        status.releaseAfterCancel(7, null, TECH.id());
        status.releaseAfterCancel(7, "IN_PROGRESS", null);
        verifyNoInteractions(duty, statusDao);
    }

    // ---- ids that do not exist ----

    @Test
    void everyStatusActionOnAMissingTicketIsNotFoundWithoutAudit() {
        when(ticketDao.findById(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> status.changeStatus(TECH, -1, TicketStatus.IN_PROGRESS, null, IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> status.changeStatus(TECH, 0, null, null, IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> status.confirm(OWNER, Long.MAX_VALUE, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> status.rate(OWNER, Long.MAX_VALUE, 3, null, IP))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(audit);
    }

    @Test
    void aResolveForIncidentOfAMissingTicketIsASkipNotAnError() {
        when(ticketDao.findById(anyLong())).thenReturn(Optional.empty());
        assertThat(status.resolveForIncident(ADMIN, 99, 3, "Replaced the access point.", IP)).isFalse();
    }

    // ---- incidents ----

    @Test
    void resolveAllOnAnIncidentWithNoLinkedTicketsResolvesItWithZeroCounts() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(3)).thenReturn(Optional.of(incident(3, "OPEN")));
        when(incidentDao.findTickets(3)).thenReturn(List.of());
        when(incidentDao.countActiveTickets(3)).thenReturn(0);
        when(incidentDao.markResolved(3)).thenReturn(1);

        IncidentResolveResult result = service.resolveAll(TECH, 3, "Restarted the switch.", IP);

        assertThat(result).isEqualTo(new IncidentResolveResult(0, 0, true));
        verify(audit).log(TECH.id(), "INCIDENT_RESOLVED", "INCIDENT", 3L, "resolved=0 skipped=0", IP);
        verifyNoInteractions(statusMock, duty);
    }

    @Test
    void resolveAllOnAResolvedIncidentIsRefusedBeforeAnyTicketIsTouched() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(3)).thenReturn(Optional.of(incident(3, "RESOLVED")));

        assertThatThrownBy(() -> service.resolveAll(ADMIN, 3, "Restarted the switch.", IP))
                .isInstanceOf(TicketStateException.class);
        verifyNoInteractions(statusMock);
        verify(incidentDao, never()).markResolved(anyLong());
    }

    @Test
    void resolveAllOnAMissingIncidentIs404() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(anyLong())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resolveAll(ADMIN, 404, "Restarted the switch.", IP))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void detachOfATicketThatIsNotLinkedToThisIncidentChangesNothing() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(3)).thenReturn(Optional.of(incident(3, "OPEN")));
        when(ticketDao.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.OPEN, null, null)));
        when(ticketDao.findById(8L)).thenReturn(Optional.of(ticket(8, TicketStatus.OPEN, null, 4L)));

        assertThatThrownBy(() -> service.detach(ADMIN, 3, 7, IP)).isInstanceOf(TicketStateException.class);
        assertThatThrownBy(() -> service.detach(ADMIN, 3, 8, IP)).isInstanceOf(TicketStateException.class);
        verify(incidentDao, never()).detach(anyLong(), anyLong());
        verify(audit, never()).log(any(), eq("INCIDENT_TICKET_DETACHED"), any(), any(), any(), any());
    }

    @Test
    void linkingATicketThatBelongsToAnotherIncidentIsRefused() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(3)).thenReturn(Optional.of(incident(3, "OPEN")));
        when(ticketDao.findById(8L)).thenReturn(Optional.of(ticket(8, TicketStatus.OPEN, null, 4L)));

        assertThatThrownBy(() -> service.link(ADMIN, 3, 8, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessageContaining("another incident");
        verify(incidentDao, never()).link(anyLong(), anyLong());
    }

    @Test
    void linkingAFinishedTicketIsRefused() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(3)).thenReturn(Optional.of(incident(3, "OPEN")));
        when(ticketDao.findById(9L)).thenReturn(Optional.of(ticket(9, TicketStatus.CLOSED, null, null)));

        assertThatThrownBy(() -> service.link(ADMIN, 3, 9, IP)).isInstanceOf(TicketStateException.class);
        verify(incidentDao, never()).link(anyLong(), anyLong());
    }

    @Test
    void aTechnicianLinkingSomeoneElsesTicketIs403AndAudited() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findById(3)).thenReturn(Optional.of(incident(3, "OPEN")));
        when(ticketDao.findById(7L)).thenReturn(Optional.of(ticket(7, TicketStatus.IN_PROGRESS, OTHER_TECH.id(),
                null)));

        assertThatThrownBy(() -> service.link(TECH, 3, 7, IP)).isInstanceOf(ForbiddenException.class);
        verify(audit).log(TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", 7L, "link", IP);
        verify(incidentDao, never()).link(anyLong(), anyLong());
    }

    @Test
    void createWithTheSameTicketListedSeveralTimesAndNullsLinksItOnce() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.insert(anyString(), any(), anyLong())).thenReturn(5L);
        when(ticketDao.findById(3L)).thenReturn(Optional.of(ticket(3, TicketStatus.OPEN, null, null)));
        when(incidentDao.link(3, 5)).thenReturn(1);

        long id = service.create(TECH, "Wi-Fi outage in Lab 2", null, Arrays.asList(3L, 3L, null, 3L), IP);

        assertThat(id).isEqualTo(5);
        verify(incidentDao, times(1)).link(3, 5);
        verify(audit, times(1)).log(TECH.id(), "INCIDENT_TICKET_LINKED", "TICKET", 3L, "incident 5", IP);
    }

    @Test
    void createWithAnUnknownTicketIdOrNoListCreatesTheIncidentWithoutLinks() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.insert(anyString(), any(), anyLong())).thenReturn(5L);
        when(ticketDao.findById(anyLong())).thenReturn(Optional.empty());

        service.create(ADMIN, "Wi-Fi outage in Lab 2", null, List.of(Long.MAX_VALUE, -1L, 0L), IP);
        service.create(ADMIN, "Wi-Fi outage in Lab 2", null, null, IP);

        verify(incidentDao, never()).link(anyLong(), anyLong());
    }

    @Test
    void createWithFiftyOneDistinctTicketsIsRefusedBeforeTheInsert() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        List<Long> ids = java.util.stream.LongStream.rangeClosed(1, 51).boxed().toList();

        assertThatThrownBy(() -> service.create(ADMIN, "Wi-Fi outage in Lab 2", null, ids, IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(incidentDao, never()).insert(anyString(), any(), anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"    ", "abcd", " abcd "})
    void createWithATitleShortAfterTrimmingIsRefused(String title) {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        assertThatThrownBy(() -> service.create(ADMIN, title, null, List.of(), IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(incidentDao, never()).insert(anyString(), any(), anyLong());
    }

    @Test
    void aUserNeverReachesAnyIncidentMethod() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        assertThatThrownBy(() -> service.list(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.suggestions(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.create(OWNER, "Wi-Fi outage", null, List.of(), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.resolveAll(null, 3, "Restarted it.", IP))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(incidentDao);
    }

    // ---- suggestions ----

    @Test
    void theSeedTicketsThreeToFiveFormOneSuggestionAndOtherPlacesOrOldTicketsDoNot() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findUnlinkedActive()).thenReturn(List.of(
                unlinked(2, 1, 5, T0.minusDays(2)),          // Software, Lab 1: alone
                unlinked(30, 2, 1, T0.minusMinutes(300)),    // same place and category, far too early
                unlinked(3, 2, 1, T0.minusMinutes(40)),
                unlinked(4, 2, 1, T0.minusMinutes(35)),
                unlinked(5, 2, 1, T0.minusMinutes(30)),
                unlinked(31, 4, 1, T0.minusMinutes(30))));   // same category, other place

        List<IncidentSuggestion> suggestions = service.suggestions(ADMIN);

        assertThat(suggestions).hasSize(1);
        assertThat(suggestions.get(0).ticketIds()).containsExactly(3L, 4L, 5L);
        verify(incidentDao, never()).link(anyLong(), anyLong());
    }

    @Test
    void aTicketExactlyAtTheEdgeOfTheWindowIsIncludedAndOneMinuteMoreIsNot() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findUnlinkedActive()).thenReturn(List.of(
                unlinked(1, 2, 1, T0.minusMinutes(121)),
                unlinked(2, 2, 1, T0.minusMinutes(120)),
                unlinked(3, 2, 1, T0)));

        assertThat(service.suggestions(TECH).get(0).ticketIds()).containsExactly(2L, 3L);
    }

    @Test
    void aWindowOfZeroStillGroupsTicketsReportedInTheSameMinute() {
        IncidentServiceImpl service = incidents(statusMock, 0, 2);
        when(incidentDao.findUnlinkedActive()).thenReturn(List.of(
                unlinked(1, 2, 1, T0), unlinked(2, 2, 1, T0), unlinked(3, 2, 1, T0.minusSeconds(1))));

        assertThat(service.suggestions(ADMIN).get(0).ticketIds()).containsExactly(1L, 2L);
    }

    @Test
    void noUnlinkedTicketsGiveNoSuggestions() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        when(incidentDao.findUnlinkedActive()).thenReturn(List.of());
        assertThat(service.suggestions(ADMIN)).isEmpty();
    }

    @Test
    void aTechnicianIsNotSuggestedAGroupThatOnlyReachesTheMinimumWithSomeoneElsesTickets() {
        IncidentServiceImpl service = incidents(statusMock, 120, 2);
        UnlinkedTicket mine = unlinked(3, 2, 1, T0);
        UnlinkedTicket others = new UnlinkedTicket(4, "T4", "IN_PROGRESS", OTHER_TECH.id(), 2, 1, T0,
                "Computer Lab 2", "Block A", "Network");
        when(incidentDao.findUnlinkedActive()).thenReturn(List.of(mine, others));

        assertThat(service.suggestions(TECH)).isEmpty();
        assertThat(service.suggestions(ADMIN)).hasSize(1);
    }
}
