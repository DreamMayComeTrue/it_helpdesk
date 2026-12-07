package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Location;
import com.rootcause.fixdesk.ticket.LocationDao;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Transactional;

/** Incidents with mocked DAOs, a mocked StatusService and the real view and work rules. */
class IncidentServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final long INCIDENT_ID = 3;
    private static final long OTHER_INCIDENT_ID = 4;
    private static final long LAB_2 = 4;
    private static final long LAB_3 = 5;
    private static final long NETWORK = 2;
    private static final long PRINTER = 3;
    private static final String TITLE = "Wi-Fi down in Computer Lab 2";
    private static final String NOTE = "Restarted the access point and checked three laptops.";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final IncidentDao incidentDao = mock(IncidentDao.class);
    private final TicketDao ticketDao = mock(TicketDao.class);
    private final LocationDao locationDao = mock(LocationDao.class);
    private final StatusDao statusDao = mock(StatusDao.class);
    private final StatusService statusService = mock(StatusService.class);
    private final DutyService duty = mock(DutyService.class);
    private final UserDao userDao = mock(UserDao.class);
    private final AuditService audit = mock(AuditService.class);

    private final IncidentServiceImpl service = serviceWith(new IncidentProperties.Suggest(120, 2));

    private IncidentServiceImpl serviceWith(IncidentProperties.Suggest suggest) {
        return new IncidentServiceImpl(incidentDao, ticketDao, locationDao, statusDao, statusService, duty,
                userDao, new OwnershipChecker(), new WorkRules(), audit, new IncidentProperties(suggest));
    }

    // ---- fixtures ----

    private static Incident incident(long id, String status) {
        return new Incident(id, TITLE, LAB_2, status, TECH.id(), NINE,
                Incident.RESOLVED.equals(status) ? NINE.plusHours(2) : null, "Computer Lab 2", "Block A", "Farid");
    }

    private void incidentIs(String status) {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.of(incident(INCIDENT_ID, status)));
    }

    /** A ticket reported by user 10. */
    private static Ticket ticket(long id, TicketStatus status, Long assigneeId, Long incidentId) {
        return new Ticket(id, "Wi-Fi keeps dropping", "The laptops lose the network every few minutes.", NETWORK,
                LAB_2, incidentId, OWNER.id(), assigneeId, status.name(), "PENDING", null, null, "NONE", false, true,
                null, null, null, NINE, NINE, null, "Network", "Computer Lab 2", "Block A", "Aina",
                assigneeId == null ? null : "Farid");
    }

    private void stored(Ticket ticket) {
        when(ticketDao.findById(ticket.id())).thenReturn(Optional.of(ticket));
    }

    private static LinkedTicket linked(long id, TicketStatus status, Long assigneeId) {
        return new LinkedTicket(id, "Wi-Fi keeps dropping #" + id, status.name(), "HIGH", OWNER.id(), assigneeId,
                assigneeId == null ? null : "Technician " + assigneeId);
    }

    private static UnlinkedTicket unlinked(long id, Long assigneeId, long locationId, long categoryId,
                                           LocalDateTime createdAt) {
        return new UnlinkedTicket(id, "Wi-Fi keeps dropping #" + id,
                assigneeId == null ? TicketStatus.OPEN.name() : TicketStatus.IN_PROGRESS.name(), assigneeId,
                locationId, categoryId, createdAt, locationId == LAB_2 ? "Computer Lab 2" : "Computer Lab 3",
                "Block A", categoryId == NETWORK ? "Network" : "Printer");
    }

    private static UnlinkedTicket unlinked(long id, LocalDateTime createdAt) {
        return unlinked(id, null, LAB_2, NETWORK, createdAt);
    }

    private void unlinkedAre(UnlinkedTicket... tickets) {
        when(incidentDao.findUnlinkedActive()).thenReturn(List.of(tickets));
    }

    private void nothingWasWritten() {
        verify(incidentDao, never()).insert(any(), any(), anyLong());
        verify(incidentDao, never()).link(anyLong(), anyLong());
        verify(incidentDao, never()).detach(anyLong(), anyLong());
        verify(incidentDao, never()).markResolved(anyLong());
        verifyNoInteractions(statusService);
        verifyNoInteractions(duty);
    }

    private void nothingWasAudited() {
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    private void onlyTheDenialWasAudited(SessionUser who, long ticketId, String attempt) {
        verify(audit).log(who.id(), "TICKET_ACCESS_DENIED", "TICKET", ticketId, attempt, IP);
        verifyNoMoreInteractions(audit);
    }

    // ---- staff only (the second lock behind RoleGuard) ----

    @Test
    void aUserIsRefusedByEveryMethodBeforeAnythingIsRead() {
        assertThatThrownBy(() -> service.list(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.suggestions(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.formOptions(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.detail(OWNER, INCIDENT_ID)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.create(OWNER, TITLE, null, List.of(), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.link(OWNER, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.detach(OWNER, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.resolveAll(OWNER, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.list(null)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(incidentDao, ticketDao, locationDao, statusDao, statusService, duty);
    }

    @Test
    void aUserWhoGetsPastTheRouteGuardIsOnRecordForEveryMethod() {
        assertThatThrownBy(() -> service.list(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.suggestions(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.formOptions(OWNER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.detail(OWNER, INCIDENT_ID)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.create(OWNER, TITLE, null, List.of(5L), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.link(OWNER, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.detach(OWNER, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.resolveAll(OWNER, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);

        // A fixed code and no entity: neither an incident nor a ticket was looked at. The four methods
        // that only read are not given an address.
        verify(audit, times(4)).log(OWNER.id(), "ACCESS_DENIED", null, null, "incidents", null);
        verify(audit, times(4)).log(OWNER.id(), "ACCESS_DENIED", null, null, "incidents", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aRequestWithNobodySignedInIsRefusedAndHasNobodyToRecord() {
        assertThatThrownBy(() -> service.list(null)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.create(null, TITLE, null, List.of(), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.resolveAll(null, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(audit, incidentDao, ticketDao, statusService);
    }

    @Test
    void staffWhoOnlyReadAreNeverRecordedAsRefused() {
        incidentIs(Incident.OPEN);

        for (SessionUser staff : List.of(TECH, ADMIN)) {
            service.list(staff);
            service.suggestions(staff);
            service.formOptions(staff);
            service.detail(staff, INCIDENT_ID);
        }

        verifyNoInteractions(audit);
    }

    @Test
    void staffGetTheListAsTheDaoReturnsIt() {
        List<IncidentSummary> all = List.of(new IncidentSummary(INCIDENT_ID, TITLE, Incident.OPEN, NINE, null,
                "Computer Lab 2", "Block A", "Farid", 3, 2));
        when(incidentDao.findAll()).thenReturn(all);

        assertThat(service.list(TECH)).isEqualTo(all);
        assertThat(service.list(ADMIN)).isEqualTo(all);
    }

    // ---- create (AC-20) ----

    @Test
    void staffCreateAnIncidentWithALocationAndNoTickets() {
        when(locationDao.isVisible(LAB_2)).thenReturn(true);
        when(incidentDao.insert(TITLE, LAB_2, TECH.id())).thenReturn(INCIDENT_ID);

        assertThat(service.create(TECH, "  " + TITLE + "  ", LAB_2, List.of(), IP)).isEqualTo(INCIDENT_ID);

        verify(incidentDao).insert(TITLE, LAB_2, TECH.id());
        // The location id only: the title is free text and stays out of the audit log.
        verify(audit).log(TECH.id(), "INCIDENT_CREATED", "INCIDENT", INCIDENT_ID, "location=" + LAB_2, IP);
        verifyNoMoreInteractions(audit);
        verify(incidentDao, never()).link(anyLong(), anyLong());
    }

    @Test
    void theLocationIsOptional() {
        when(incidentDao.insert(TITLE, null, ADMIN.id())).thenReturn(INCIDENT_ID);

        assertThat(service.create(ADMIN, TITLE, null, null, IP)).isEqualTo(INCIDENT_ID);

        verify(audit).log(ADMIN.id(), "INCIDENT_CREATED", "INCIDENT", INCIDENT_ID, "location=none", IP);
        verifyNoInteractions(locationDao);
    }

    @Test
    void aLocationThatIsHiddenOrDoesNotExistIsRefusedAndNothingIsSaved() {
        when(locationDao.isVisible(99)).thenReturn(false);

        assertThatThrownBy(() -> service.create(TECH, TITLE, 99L, List.of(5L), IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void aTitleOfTheWrongLengthIsRefusedAndNothingIsSaved() {
        for (String title : Arrays.asList(null, "", "    ", "Wifi", "x".repeat(151))) {
            assertThatThrownBy(() -> service.create(TECH, title, null, List.of(), IP))
                    .as("title: " + title).isInstanceOf(IllegalArgumentException.class);
        }

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void theShortestAndTheLongestTitleAreAccepted() {
        when(incidentDao.insert(any(), any(), anyLong())).thenReturn(INCIDENT_ID);

        service.create(TECH, "Wi-Fi", null, List.of(), IP);
        service.create(TECH, "x".repeat(150), null, List.of(), IP);

        verify(incidentDao).insert("Wi-Fi", null, TECH.id());
        verify(incidentDao).insert("x".repeat(150), null, TECH.id());
    }

    @Test
    void moreThanFiftyTicketsAtOnceAreRefusedAndNothingIsSaved() {
        List<Long> fiftyOne = LongStream.rangeClosed(1, 51).boxed().toList();

        assertThatThrownBy(() -> service.create(ADMIN, TITLE, null, fiftyOne, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void createLinksEachListedTicketOnceAndAuditsEachLink() {
        when(incidentDao.insert(TITLE, null, TECH.id())).thenReturn(INCIDENT_ID);
        stored(ticket(3, TicketStatus.OPEN, null, null));
        stored(ticket(4, TicketStatus.IN_PROGRESS, TECH.id(), null));
        when(incidentDao.link(anyLong(), eq(INCIDENT_ID))).thenReturn(1);
        List<Long> ids = new ArrayList<>(List.of(3L, 4L, 3L));
        ids.add(null);

        service.create(TECH, TITLE, null, ids, IP);

        verify(incidentDao).link(3, INCIDENT_ID);
        verify(incidentDao).link(4, INCIDENT_ID);
        verify(audit).log(TECH.id(), "INCIDENT_CREATED", "INCIDENT", INCIDENT_ID, "location=none", IP);
        verify(audit).log(TECH.id(), "INCIDENT_TICKET_LINKED", "TICKET", 3L, "incident " + INCIDENT_ID, IP);
        verify(audit).log(TECH.id(), "INCIDENT_TICKET_LINKED", "TICKET", 4L, "incident " + INCIDENT_ID, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void createLeavesOutATicketThatIsMissingNotWorkableOrNoLongerLinkable() {
        when(incidentDao.insert(TITLE, null, TECH.id())).thenReturn(INCIDENT_ID);
        stored(ticket(3, TicketStatus.OPEN, null, null));
        // 4 belongs to another technician, 5 does not exist, 6 was closed a moment ago (the UPDATE matches no row).
        stored(ticket(4, TicketStatus.IN_PROGRESS, OTHER_TECH.id(), null));
        when(ticketDao.findById(5)).thenReturn(Optional.empty());
        stored(ticket(6, TicketStatus.OPEN, null, null));
        when(incidentDao.link(3, INCIDENT_ID)).thenReturn(1);
        when(incidentDao.link(6, INCIDENT_ID)).thenReturn(0);

        assertThat(service.create(TECH, TITLE, null, List.of(3L, 4L, 5L, 6L), IP)).isEqualTo(INCIDENT_ID);

        verify(incidentDao, never()).link(4, INCIDENT_ID);
        verify(incidentDao, never()).link(5, INCIDENT_ID);
        verify(audit).log(TECH.id(), "INCIDENT_CREATED", "INCIDENT", INCIDENT_ID, "location=none", IP);
        verify(audit).log(TECH.id(), "INCIDENT_TICKET_LINKED", "TICKET", 3L, "incident " + INCIDENT_ID, IP);
        // The one that exists but is not theirs to work on is on record; the missing one is not.
        verify(audit).log(TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", 4L, "incident-create", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void createAuditsEachListedTicketTheActorMayNotWorkOnAndStillCreatesTheIncident() {
        when(incidentDao.insert(TITLE, null, TECH.id())).thenReturn(INCIDENT_ID);
        stored(ticket(4, TicketStatus.IN_PROGRESS, OTHER_TECH.id(), null));
        stored(ticket(6, TicketStatus.OPEN, OTHER_TECH.id(), null));
        // Closed: not theirs to see any more, so not theirs to group either.
        stored(ticket(7, TicketStatus.CLOSED, null, null));
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThat(service.create(TECH, TITLE, null, List.of(4L, 6L, 7L, 99L, 4L), IP)).isEqualTo(INCIDENT_ID);

        verify(incidentDao, never()).link(anyLong(), anyLong());
        verify(audit).log(TECH.id(), "INCIDENT_CREATED", "INCIDENT", INCIDENT_ID, "location=none", IP);
        // Once for each ticket, also when it was listed twice, and a fixed code as the detail.
        verify(audit).log(TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", 4L, "incident-create", IP);
        verify(audit).log(TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", 6L, "incident-create", IP);
        verify(audit).log(TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", 7L, "incident-create", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anAdminMayWorkOnEveryTicketSoCreateAuditsNoRefusal() {
        when(incidentDao.insert(TITLE, null, ADMIN.id())).thenReturn(INCIDENT_ID);
        stored(ticket(4, TicketStatus.IN_PROGRESS, OTHER_TECH.id(), null));
        when(incidentDao.link(4, INCIDENT_ID)).thenReturn(1);

        service.create(ADMIN, TITLE, null, List.of(4L), IP);

        verify(audit, never()).log(any(), eq("TICKET_ACCESS_DENIED"), any(), any(), any(), any());
    }

    @Test
    void theAuditDetailNeverCarriesTheTitleOrTheNote() {
        when(incidentDao.insert(any(), any(), anyLong())).thenReturn(INCIDENT_ID);
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of());
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        service.create(ADMIN, TITLE, null, List.of(), IP);
        service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP);

        verify(audit).log(eq(ADMIN.id()), eq("INCIDENT_CREATED"), any(), any(),
                argThat((String detail) -> !detail.contains("Wi-Fi")), eq(IP));
        verify(audit).log(eq(ADMIN.id()), eq("INCIDENT_RESOLVED"), any(), any(),
                argThat((String detail) -> !detail.contains("Restarted")), eq(IP));
    }

    // ---- link (AC-21) ----

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS"})
    void anUnlinkedActiveTicketIsLinkedAndAudited(TicketStatus status) {
        incidentIs(Incident.OPEN);
        stored(ticket(5, status, status == TicketStatus.OPEN ? null : (Long) TECH.id(), null));
        when(incidentDao.link(5, INCIDENT_ID)).thenReturn(1);

        service.link(TECH, INCIDENT_ID, 5, IP);

        verify(incidentDao).link(5, INCIDENT_ID);
        verify(audit).log(TECH.id(), "INCIDENT_TICKET_LINKED", "TICKET", 5L, "incident " + INCIDENT_ID, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anAdminLinksATicketOfAnyTechnician() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.IN_PROGRESS, OTHER_TECH.id(), null));
        when(incidentDao.link(5, INCIDENT_ID)).thenReturn(1);

        service.link(ADMIN, INCIDENT_ID, 5, IP);

        verify(incidentDao).link(5, INCIDENT_ID);
    }

    @Test
    void linkingToAResolvedIncidentIsRefused() {
        incidentIs(Incident.RESOLVED);
        stored(ticket(5, TicketStatus.OPEN, null, null));

        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This incident is already resolved.");

        nothingWasWritten();
        nothingWasAudited();
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS"}, mode = EnumSource.Mode.EXCLUDE)
    void linkingATicketThatIsNotActiveIsRefused(TicketStatus status) {
        incidentIs(Incident.OPEN);
        stored(ticket(5, status, null, null));

        assertThatThrownBy(() -> service.link(ADMIN, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("Only open tickets and tickets in progress can be linked.");

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void linkingATicketThatIsAlreadyLinkedIsRefused() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.OPEN, null, INCIDENT_ID));
        stored(ticket(6, TicketStatus.OPEN, null, OTHER_INCIDENT_ID));

        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("This ticket is already linked to this incident.");
        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 6, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("This ticket already belongs to another incident. Detach it there first.");

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void aTechnicianCannotLinkATicketTheyCannotWorkOnAndTheAttemptIsAudited() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.IN_PROGRESS, OTHER_TECH.id(), null));

        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);

        nothingWasWritten();
        onlyTheDenialWasAudited(TECH, 5, "link");
    }

    @Test
    void theAccessCheckComesBeforeTheStateOfTheIncident() {
        // A technician must not learn from the message whether a ticket of someone else exists in some state.
        incidentIs(Incident.RESOLVED);
        stored(ticket(5, TicketStatus.CLOSED, OTHER_TECH.id(), OTHER_INCIDENT_ID));

        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(TECH, 5, "link");
    }

    @Test
    void linkingToAMissingIncidentOrAMissingTicketIsNotFound() {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(NotFoundException.class);

        incidentIs(Incident.OPEN);
        when(ticketDao.findById(5)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(NotFoundException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void aLinkThatMatchesNoRowIsReportedAndNotAudited() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.OPEN, null, null));
        when(incidentDao.link(5, INCIDENT_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.link(TECH, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("This ticket or the incident changed just now. Check the incident and try again.");

        nothingWasAudited();
    }

    // ---- detach (AC-22) ----

    @Test
    void aLinkedTicketIsDetachedAndKeepsItsStatusAndHistory() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.IN_PROGRESS, TECH.id(), INCIDENT_ID));
        when(incidentDao.detach(5, INCIDENT_ID)).thenReturn(1);

        service.detach(TECH, INCIDENT_ID, 5, IP);

        verify(incidentDao).detach(5, INCIDENT_ID);
        verify(audit).log(TECH.id(), "INCIDENT_TICKET_DETACHED", "TICKET", 5L, "incident " + INCIDENT_ID, IP);
        verifyNoMoreInteractions(audit);
        // Only the link is cleared: no status change, no history row, no duty change.
        verifyNoInteractions(statusService, statusDao, duty);
        verify(ticketDao, never()).insertStatusHistory(anyLong(), any(), any(), anyLong(), any());
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"RESOLVED", "CLOSED", "IN_PROGRESS"})
    void nothingIsDetachedFromAResolvedIncident(TicketStatus status) {
        incidentIs(Incident.RESOLVED);
        stored(ticket(5, status, TECH.id(), INCIDENT_ID));

        assertThatThrownBy(() -> service.detach(ADMIN, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This incident is already resolved.");

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void whenDetachingTheAccessCheckComesBeforeTheStateOfTheIncident() {
        // A technician must not learn from the message anything about a ticket of someone else.
        incidentIs(Incident.RESOLVED);
        stored(ticket(5, TicketStatus.RESOLVED, OTHER_TECH.id(), INCIDENT_ID));

        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);

        nothingWasWritten();
        onlyTheDenialWasAudited(TECH, 5, "detach");
    }

    @Test
    void detachingATicketOfAnotherIncidentOrOfNoneIsRefused() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.OPEN, null, OTHER_INCIDENT_ID));
        stored(ticket(6, TicketStatus.OPEN, null, null));

        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This ticket is not linked to this incident.");
        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 6, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This ticket is not linked to this incident.");

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void aTechnicianCannotDetachATicketTheyCannotWorkOnAndTheAttemptIsAudited() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.IN_PROGRESS, OTHER_TECH.id(), INCIDENT_ID));

        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(ForbiddenException.class);

        nothingWasWritten();
        onlyTheDenialWasAudited(TECH, 5, "detach");
    }

    @Test
    void detachingFromAMissingIncidentOrAMissingTicketIsNotFound() {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(NotFoundException.class);

        incidentIs(Incident.OPEN);
        when(ticketDao.findById(5)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 5, IP)).isInstanceOf(NotFoundException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void aDetachThatMatchesNoRowIsReportedAndNotAudited() {
        incidentIs(Incident.OPEN);
        stored(ticket(5, TicketStatus.OPEN, null, INCIDENT_ID));
        when(incidentDao.detach(5, INCIDENT_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.detach(TECH, INCIDENT_ID, 5, IP))
                .isInstanceOf(TicketStateException.class);

        nothingWasAudited();
    }

    // ---- resolve all (AC-23) ----

    @Test
    void resolveAllResolvesEachActiveTicketThroughTheStatusServiceAndThenTheIncident() {
        incidentIs(Incident.OPEN);
        // 5 is open, 6 is in progress with this technician, 7 was resolved earlier.
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.OPEN, null), linked(6, TicketStatus.IN_PROGRESS, TECH.id()),
                        linked(7, TicketStatus.RESOLVED, OTHER_TECH.id())),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id()), linked(6, TicketStatus.RESOLVED, TECH.id()),
                        linked(7, TicketStatus.RESOLVED, OTHER_TECH.id())));
        when(statusService.resolveForIncident(eq(TECH), anyLong(), eq(INCIDENT_ID), eq(NOTE), eq(IP)))
                .thenReturn(true);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(0);
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        IncidentResolveResult result = service.resolveAll(TECH, INCIDENT_ID, "  " + NOTE + "  ", IP);

        assertThat(result).isEqualTo(new IncidentResolveResult(2, 0, true));
        // Each ticket gets its own note and history rows from the status service; the finished one is left alone.
        verify(statusService).resolveForIncident(TECH, 5, INCIDENT_ID, NOTE, IP);
        verify(statusService).resolveForIncident(TECH, 6, INCIDENT_ID, NOTE, IP);
        verify(statusService, never()).resolveForIncident(any(), eq(7L), anyLong(), any(), any());
        verify(incidentDao).markResolved(INCIDENT_ID);
        verify(audit).log(TECH.id(), "INCIDENT_RESOLVED", "INCIDENT", INCIDENT_ID, "resolved=2 skipped=0", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void theTechnicianIsReleasedOnceAfterAllTicketsAndOnlyWhenNothingIsLeftInProgress() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.OPEN, null), linked(6, TicketStatus.IN_PROGRESS, TECH.id())),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id()), linked(6, TicketStatus.RESOLVED, TECH.id())));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(0);
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        service.resolveAll(TECH, INCIDENT_ID, NOTE, IP);

        InOrder order = inOrder(statusService, duty);
        order.verify(statusService).resolveForIncident(TECH, 5, INCIDENT_ID, NOTE, IP);
        order.verify(statusService).resolveForIncident(TECH, 6, INCIDENT_ID, NOTE, IP);
        order.verify(duty).releaseAfterWork(TECH.id(), TECH.id(), 6, IP);
        verifyNoMoreInteractions(duty);
    }

    @Test
    void aTechnicianWithAnotherTicketInProgressStaysBusy() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.IN_PROGRESS, TECH.id())),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id())));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);
        when(statusDao.countInProgressByAssignee(TECH.id())).thenReturn(1);
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        service.resolveAll(TECH, INCIDENT_ID, NOTE, IP);

        verifyNoInteractions(duty);
    }

    @Test
    void anAdminResolvingForTwoTechniciansReleasesEachOfThem() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.IN_PROGRESS, TECH.id()),
                        linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id())),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id()),
                        linked(6, TicketStatus.RESOLVED, OTHER_TECH.id())));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP);

        verify(duty).releaseAfterWork(TECH.id(), ADMIN.id(), 5, IP);
        verify(duty).releaseAfterWork(OTHER_TECH.id(), ADMIN.id(), 6, IP);
        verifyNoMoreInteractions(duty);
    }

    @Test
    void ticketsTheTechnicianCannotWorkOnAreSkippedCountedAndKeepTheIncidentOpen() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.IN_PROGRESS, TECH.id()),
                        linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id())),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id()),
                        linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id())));
        when(statusService.resolveForIncident(TECH, 5, INCIDENT_ID, NOTE, IP)).thenReturn(true);
        when(statusService.resolveForIncident(TECH, 6, INCIDENT_ID, NOTE, IP)).thenReturn(false);
        // The UPDATE of the incident finds ticket 6 still in progress and matches no row.
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(0);

        IncidentResolveResult result = service.resolveAll(TECH, INCIDENT_ID, NOTE, IP);

        assertThat(result).isEqualTo(new IncidentResolveResult(1, 1, false));
        // The other technician's duty status is not touched, and the incident is not reported as resolved.
        verify(duty).releaseAfterWork(TECH.id(), TECH.id(), 5, IP);
        verifyNoMoreInteractions(duty);
        nothingWasAudited();
    }

    @Test
    void anIncidentWithNoActiveTicketLeftIsResolvedWithoutTouchingAnyTicket() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of(linked(7, TicketStatus.CLOSED, TECH.id())));
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        assertThat(service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP)).isEqualTo(new IncidentResolveResult(0, 0, true));

        verifyNoInteractions(statusService, duty);
        verify(audit).log(ADMIN.id(), "INCIDENT_RESOLVED", "INCIDENT", INCIDENT_ID, "resolved=0 skipped=0", IP);
    }

    @Test
    void anIncidentResolvedByAnotherRequestInTheSameMomentIsNotAuditedTwice() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of());
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(0);

        service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP);

        nothingWasAudited();
    }

    @Test
    void resolvingAnIncidentThatIsAlreadyResolvedIsRefused() {
        incidentIs(Incident.RESOLVED);

        assertThatThrownBy(() -> service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(TicketStateException.class).hasMessage("This incident is already resolved.");

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void resolvingAMissingIncidentIsNotFound() {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(NotFoundException.class);

        nothingWasWritten();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4, 501})
    void aResolutionNoteOfTheWrongLengthIsRefusedBeforeAnyTicketIsTouched(int length) {
        incidentIs(Incident.OPEN);

        assertThatThrownBy(() -> service.resolveAll(ADMIN, INCIDENT_ID, "x".repeat(length), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.resolveAll(ADMIN, INCIDENT_ID, null, IP))
                .isInstanceOf(IllegalArgumentException.class);

        verify(incidentDao, never()).findTickets(anyLong());
        nothingWasWritten();
        nothingWasAudited();
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 500})
    void theShortestAndTheLongestNoteAreAccepted(int length) {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of(linked(5, TicketStatus.OPEN, null)));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);

        service.resolveAll(ADMIN, INCIDENT_ID, "x".repeat(length), IP);

        verify(statusService).resolveForIncident(ADMIN, 5, INCIDENT_ID, "x".repeat(length), IP);
    }

    // ---- resolve all: the lock on each technician, and the incident decided by its own UPDATE ----

    @Test
    void resolveAllLocksEveryoneWhoseTicketIsResolvedLowestIdFirstAndBeforeAnyTicketIsChanged() {
        incidentIs(Incident.OPEN);
        // Listed out of order on purpose. 8 is free, so the admin will hold it; 7 was resolved earlier.
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id()),
                        linked(5, TicketStatus.IN_PROGRESS, TECH.id()),
                        linked(8, TicketStatus.OPEN, null),
                        linked(7, TicketStatus.RESOLVED, 22L)),
                List.of(linked(6, TicketStatus.RESOLVED, OTHER_TECH.id()),
                        linked(5, TicketStatus.RESOLVED, TECH.id()),
                        linked(8, TicketStatus.RESOLVED, ADMIN.id()),
                        linked(7, TicketStatus.RESOLVED, 22L)));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP);

        InOrder order = inOrder(userDao, statusService, statusDao, incidentDao);
        order.verify(userDao).lockById(ADMIN.id());
        order.verify(userDao).lockById(TECH.id());
        order.verify(userDao).lockById(OTHER_TECH.id());
        order.verify(statusService).resolveForIncident(ADMIN, 6, INCIDENT_ID, NOTE, IP);
        order.verify(statusService).resolveForIncident(ADMIN, 5, INCIDENT_ID, NOTE, IP);
        order.verify(statusService).resolveForIncident(ADMIN, 8, INCIDENT_ID, NOTE, IP);
        order.verify(statusDao, times(3)).countInProgressByAssignee(anyLong());
        order.verify(incidentDao).markResolved(INCIDENT_ID);
        // Nobody else: the technician of the ticket that was finished earlier loses and gains nothing here.
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void aTechnicianLocksTheirOwnRowOnceAndNeverTheRowOfATicketTheyCannotWorkOn() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.IN_PROGRESS, TECH.id()),
                        linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id()),
                        linked(8, TicketStatus.OPEN, null)),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id()),
                        linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id()),
                        linked(8, TicketStatus.RESOLVED, TECH.id())));
        when(statusService.resolveForIncident(TECH, 5, INCIDENT_ID, NOTE, IP)).thenReturn(true);
        when(statusService.resolveForIncident(TECH, 8, INCIDENT_ID, NOTE, IP)).thenReturn(true);

        service.resolveAll(TECH, INCIDENT_ID, NOTE, IP);

        InOrder order = inOrder(userDao, statusService, statusDao);
        order.verify(userDao).lockById(TECH.id());
        order.verify(statusService).resolveForIncident(TECH, 5, INCIDENT_ID, NOTE, IP);
        order.verify(statusDao).countInProgressByAssignee(TECH.id());
        verifyNoMoreInteractions(userDao);
        verify(statusDao, never()).countInProgressByAssignee(OTHER_TECH.id());
    }

    @Test
    void anIncidentWithNoActiveTicketLocksNobody() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of(linked(7, TicketStatus.CLOSED, TECH.id())));
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP);

        verifyNoInteractions(userDao, statusDao);
    }

    @Test
    void resolveAllIsUndoneWhenAResolvedTicketTurnsOutToBelongToSomeoneWhoWasNotLocked() {
        incidentIs(Incident.OPEN);
        // Free at the first read, so the admin locked their own row. Assigned to technician 20 before
        // it was started, and the start keeps that assignee: their row is not locked.
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.OPEN, null)),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id())));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("The tickets changed while resolving. Nothing was changed; please try again.");

        // The exception rolls the tickets back; nothing may be decided from a count that could be wrong.
        verify(statusDao, never()).countInProgressByAssignee(anyLong());
        verifyNoInteractions(duty);
        verify(incidentDao, never()).markResolved(anyLong());
        nothingWasAudited();
    }

    @Test
    void aFailureInsideOneTicketStopsTheWholeRequestWithItsMessage() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.OPEN, null), linked(6, TicketStatus.OPEN, null)));
        when(statusService.resolveForIncident(ADMIN, 5, INCIDENT_ID, NOTE, IP)).thenThrow(new TicketStateException(
                "The tickets changed while resolving. Nothing was changed; please try again."));

        assertThatThrownBy(() -> service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP))
                .isInstanceOf(TicketStateException.class)
                .hasMessage("The tickets changed while resolving. Nothing was changed; please try again.");

        verify(statusService, never()).resolveForIncident(any(), eq(6L), anyLong(), any(), any());
        verify(incidentDao, never()).markResolved(anyLong());
        verifyNoInteractions(duty);
        nothingWasAudited();
    }

    @Test
    void aTicketLinkedByAnotherRequestWhileResolvingKeepsTheIncidentOpenAndIsNotCalledResolved() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(
                List.of(linked(5, TicketStatus.IN_PROGRESS, TECH.id())),
                List.of(linked(5, TicketStatus.RESOLVED, TECH.id())));
        when(statusService.resolveForIncident(any(), anyLong(), anyLong(), any(), any())).thenReturn(true);
        // Nothing was skipped, and still the UPDATE found an active ticket: one linked a moment ago.
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(0);

        IncidentResolveResult result = service.resolveAll(TECH, INCIDENT_ID, NOTE, IP);

        assertThat(result).isEqualTo(new IncidentResolveResult(1, 0, false));
        // The ticket that was resolved stays resolved and its technician is released as usual.
        verify(duty).releaseAfterWork(TECH.id(), TECH.id(), 5, IP);
        verify(audit, never()).log(any(), eq("INCIDENT_RESOLVED"), any(), any(), any(), any());
    }

    @Test
    void theIncidentIsDecidedByItsOwnUpdateAndNeverByACountTakenBeforeIt() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of());
        when(incidentDao.markResolved(INCIDENT_ID)).thenReturn(1);

        assertThat(service.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP).incidentResolved()).isTrue();

        verify(incidentDao, never()).countActiveTickets(anyLong());
    }

    // ---- suggestions (AC-24) ----

    @Test
    void threeReportsOfOneFaultMakeOneSuggestion() {
        unlinkedAre(unlinked(3, NINE), unlinked(4, NINE.plusMinutes(20)), unlinked(5, NINE.plusMinutes(40)));

        List<IncidentSuggestion> suggestions = service.suggestions(TECH);

        assertThat(suggestions).hasSize(1);
        IncidentSuggestion suggestion = suggestions.get(0);
        assertThat(suggestion.ticketIds()).containsExactly(3L, 4L, 5L);
        assertThat(suggestion.locationId()).isEqualTo(LAB_2);
        assertThat(suggestion.locationLabel()).isEqualTo("Block A - Computer Lab 2");
        assertThat(suggestion.categoryName()).isEqualTo("Network");
        assertThat(suggestion.first()).isEqualTo(NINE);
        assertThat(suggestion.last()).isEqualTo(NINE.plusMinutes(40));
        assertThat(suggestion.suggestedTitle()).isEqualTo("Network at Block A - Computer Lab 2");
    }

    @Test
    void aSuggestionLinksNothingAndWritesNothing() {
        unlinkedAre(unlinked(3, NINE), unlinked(4, NINE.plusMinutes(20)), unlinked(5, NINE.plusMinutes(40)));

        service.suggestions(TECH);
        service.suggestions(ADMIN);

        nothingWasWritten();
        nothingWasAudited();
        verifyNoInteractions(ticketDao);
    }

    @Test
    void aTicketAtAnotherLocationOrInAnotherCategoryOrOutsideTheWindowIsNotIncluded() {
        unlinkedAre(
                // Reported 121 minutes before the newest report of the group: outside the window.
                unlinked(2, NINE.minusMinutes(81)),
                unlinked(3, NINE), unlinked(4, NINE.plusMinutes(20)), unlinked(5, NINE.plusMinutes(40)),
                unlinked(6, null, LAB_3, NETWORK, NINE.plusMinutes(10)),
                unlinked(7, null, LAB_2, PRINTER, NINE.plusMinutes(10)));

        List<IncidentSuggestion> suggestions = service.suggestions(ADMIN);

        assertThat(suggestions).hasSize(1);
        assertThat(suggestions.get(0).ticketIds()).containsExactly(3L, 4L, 5L);
    }

    @Test
    void aReportExactlyAtTheEdgeOfTheWindowIsIncluded() {
        unlinkedAre(unlinked(3, NINE), unlinked(4, NINE.plusMinutes(120)));

        assertThat(service.suggestions(ADMIN)).singleElement()
                .satisfies(s -> assertThat(s.ticketIds()).containsExactly(3L, 4L));
    }

    @Test
    void fewerReportsThanTheMinimumMakeNoSuggestion() {
        unlinkedAre(unlinked(3, NINE), unlinked(6, null, LAB_3, NETWORK, NINE));
        assertThat(service.suggestions(ADMIN)).isEmpty();

        // With a minimum of three, two reports of one fault are not enough.
        IncidentServiceImpl strict = serviceWith(new IncidentProperties.Suggest(120, 3));
        unlinkedAre(unlinked(3, NINE), unlinked(4, NINE.plusMinutes(20)));
        assertThat(strict.suggestions(ADMIN)).isEmpty();
    }

    @Test
    void theWindowComesFromTheConfiguration() {
        IncidentServiceImpl narrow = serviceWith(new IncidentProperties.Suggest(30, 2));
        unlinkedAre(unlinked(3, NINE), unlinked(4, NINE.plusMinutes(20)), unlinked(5, NINE.plusMinutes(40)));

        assertThat(narrow.suggestions(ADMIN)).singleElement()
                .satisfies(s -> assertThat(s.ticketIds()).containsExactly(4L, 5L));
    }

    @Test
    void aTechnicianIsOfferedOnlyTicketsTheyMayWorkOn() {
        unlinkedAre(unlinked(3, NINE), unlinked(4, OTHER_TECH.id(), LAB_2, NETWORK, NINE.plusMinutes(20)),
                unlinked(5, TECH.id(), LAB_2, NETWORK, NINE.plusMinutes(40)));

        assertThat(service.suggestions(TECH)).singleElement()
                .satisfies(s -> assertThat(s.ticketIds()).containsExactly(3L, 5L));
        assertThat(service.suggestions(ADMIN)).singleElement()
                .satisfies(s -> assertThat(s.ticketIds()).containsExactly(3L, 4L, 5L));
    }

    @Test
    void aGroupWithTooFewTicketsLeftForTheTechnicianIsNotSuggestedAtAll() {
        unlinkedAre(unlinked(3, NINE), unlinked(4, OTHER_TECH.id(), LAB_2, NETWORK, NINE.plusMinutes(20)));

        assertThat(service.suggestions(TECH)).isEmpty();
    }

    @Test
    void theGroupWithTheNewestReportComesFirst() {
        unlinkedAre(unlinked(3, NINE), unlinked(4, NINE.plusMinutes(20)),
                unlinked(8, null, LAB_3, NETWORK, NINE.plusHours(5)),
                unlinked(9, null, LAB_3, NETWORK, NINE.plusHours(6)));

        assertThat(service.suggestions(ADMIN)).extracting(IncidentSuggestion::locationLabel)
                .containsExactly("Block A - Computer Lab 3", "Block A - Computer Lab 2");
    }

    @Test
    void aSuggestedTitleNeverExceedsTheColumn() {
        IncidentSuggestion suggestion = new IncidentSuggestion(LAB_2, "L".repeat(140), "C".repeat(40), List.of(3L, 4L),
                NINE, NINE);

        assertThat(suggestion.suggestedTitle()).hasSize(150);
    }

    // ---- the form and the incident page (AC-26) ----

    @Test
    void theFormOffersTheVisibleLocationsAndOnlyTicketsTheActorMayWorkOn() {
        List<Location> visible = List.of(new Location(LAB_2, "Computer Lab 2", "Block A", false, null, false));
        when(locationDao.findVisible()).thenReturn(visible);
        unlinkedAre(unlinked(3, NINE), unlinked(4, OTHER_TECH.id(), LAB_2, NETWORK, NINE),
                unlinked(5, TECH.id(), LAB_2, NETWORK, NINE));

        IncidentFormOptions forTechnician = service.formOptions(TECH);
        IncidentFormOptions forAdmin = service.formOptions(ADMIN);

        assertThat(forTechnician.locations()).isEqualTo(visible);
        assertThat(forTechnician.candidates()).extracting(LinkCandidate::id).containsExactly(3L, 5L);
        assertThat(forAdmin.candidates()).extracting(LinkCandidate::id).containsExactly(3L, 4L, 5L);
        assertThat(forTechnician.candidates().get(0).label())
                .isEqualTo("#3 Wi-Fi keeps dropping #3 (Network, Block A - Computer Lab 2, Open)");
    }

    @Test
    void aTechnicianSeesNoTitleOfALinkedTicketTheyCannotView() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of(
                linked(5, TicketStatus.IN_PROGRESS, TECH.id()),
                linked(6, TicketStatus.IN_PROGRESS, OTHER_TECH.id()),
                linked(7, TicketStatus.OPEN, null)));
        unlinkedAre();

        IncidentDetail detail = service.detail(TECH, INCIDENT_ID);

        assertThat(detail.incident().id()).isEqualTo(INCIDENT_ID);
        assertThat(detail.tickets()).extracting(LinkedTicketRow::id).containsExactly(5L, 6L, 7L);
        assertThat(detail.tickets().get(0))
                .isEqualTo(new LinkedTicketRow(5, "Wi-Fi keeps dropping #5", "IN_PROGRESS", "HIGH",
                        "Technician " + TECH.id(), true));
        // The other technician's ticket: its number and status, nothing else.
        assertThat(detail.tickets().get(1)).isEqualTo(new LinkedTicketRow(6, null, "IN_PROGRESS", null, null, false));
        assertThat(detail.tickets().get(2).viewable()).isTrue();
    }

    @Test
    void anAdminSeesEveryLinkedTicket() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of(
                linked(5, TicketStatus.IN_PROGRESS, TECH.id()),
                linked(6, TicketStatus.CLOSED, OTHER_TECH.id())));
        unlinkedAre();

        assertThat(service.detail(ADMIN, INCIDENT_ID).tickets()).allMatch(LinkedTicketRow::viewable)
                .extracting(LinkedTicketRow::titleOrNull)
                .containsExactly("Wi-Fi keeps dropping #5", "Wi-Fi keeps dropping #6");
    }

    @Test
    void anOpenIncidentOffersTicketsToLinkAndAResolvedOneOffersNone() {
        incidentIs(Incident.OPEN);
        when(incidentDao.findTickets(INCIDENT_ID)).thenReturn(List.of());
        unlinkedAre(unlinked(3, NINE), unlinked(4, OTHER_TECH.id(), LAB_2, NETWORK, NINE));

        assertThat(service.detail(TECH, INCIDENT_ID).candidates()).extracting(LinkCandidate::id)
                .containsExactly(3L);

        incidentIs(Incident.RESOLVED);
        assertThat(service.detail(TECH, INCIDENT_ID).candidates()).isEmpty();
    }

    @Test
    void theIncidentPageOfAMissingIncidentIsNotFound() {
        when(incidentDao.findById(INCIDENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.detail(ADMIN, INCIDENT_ID)).isInstanceOf(NotFoundException.class);
    }

    // ---- transactions ----

    @ParameterizedTest
    @ValueSource(strings = {"create", "link", "detach", "resolveAll"})
    void everyChangeRunsInATransactionThatKeepsTheAuditRowOfARefusal(String name) {
        Method method = Arrays.stream(IncidentServiceImpl.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(name)).findFirst().orElseThrow();

        Transactional transactional = method.getAnnotation(Transactional.class);

        assertThat(transactional).as(name + " is transactional").isNotNull();
        assertThat(transactional.noRollbackFor()).containsExactly(ForbiddenException.class);
    }
}
