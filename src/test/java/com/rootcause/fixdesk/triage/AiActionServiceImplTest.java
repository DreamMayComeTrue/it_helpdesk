package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.NOON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Who sees which proposed action, and when a waiting one counts as expired (AC-38).
 * The view rule is the real one.
 */
class AiActionServiceImplTest {

    private static final SessionUser ADMIN = new SessionUser(1, "Noraini", Role.ADMIN);
    private static final SessionUser FARID = new SessionUser(2, "Farid", Role.TECHNICIAN);
    private static final SessionUser MEI_LING = new SessionUser(3, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser REPORTER = new SessionUser(8, "Siti", Role.USER);

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

    private final AiActionDao aiActionDao = mock(AiActionDao.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AiActionServiceImpl service = new AiActionServiceImpl(aiActionDao, new OwnershipChecker(),
            auditService, Clock.fixed(NOON.atZone(ZONE).toInstant(), ZONE));

    // ---- fixtures ----

    private static AiActionRecord action(long id, long ticketId, String status, LocalDateTime expiresAt,
                                         Long assigneeId, String ticketStatus) {
        return new AiActionRecord(id, ticketId, "ASSIGN", status, null, NOON.minusMinutes(20), expiresAt, null,
                null, null, REPORTER.id(), assigneeId, ticketStatus);
    }

    private void theNewestActionsAre(AiActionRecord... actions) {
        when(aiActionDao.findRecent(AiActionServiceImpl.RECENT_LIMIT)).thenReturn(List.of(actions));
    }

    // ---- who sees what ----

    @Test
    void anAdminSeesEveryAction() {
        theNewestActionsAre(
                action(4, 14, "PENDING", NOON.plusMinutes(5), null, "OPEN"),
                action(3, 13, "PENDING", NOON.plusMinutes(5), FARID.id(), "IN_PROGRESS"),
                action(2, 12, "EXECUTED", NOON.minusMinutes(5), MEI_LING.id(), "CLOSED"),
                action(1, 11, "REJECTED", NOON.minusMinutes(5), null, "CANCELLED"));

        assertThat(service.visibleTo(ADMIN)).extracting(AiActionRow::id).containsExactly(4L, 3L, 2L, 1L);
    }

    @Test
    void aTechnicianSeesOnlyActionsOnTicketsTheyMayView() {
        theNewestActionsAre(
                // A free open ticket: any technician may open it.
                action(5, 15, "PENDING", NOON.plusMinutes(5), null, "OPEN"),
                // Farid's own tickets, whatever their status.
                action(4, 14, "PENDING", NOON.plusMinutes(5), FARID.id(), "IN_PROGRESS"),
                action(3, 13, "EXECUTED", NOON.minusMinutes(5), FARID.id(), "CLOSED"),
                // Somebody else's ticket.
                action(2, 12, "PENDING", NOON.plusMinutes(5), MEI_LING.id(), "OPEN"),
                // Nobody's ticket that is no longer open.
                action(1, 11, "REJECTED", NOON.minusMinutes(5), null, "CANCELLED"));

        assertThat(service.visibleTo(FARID)).extracting(AiActionRow::id).containsExactly(5L, 4L, 3L);
        assertThat(service.visibleTo(MEI_LING)).extracting(AiActionRow::id).containsExactly(5L, 2L);
    }

    @Test
    void aTechnicianWithNothingToSeeGetsAnEmptyList() {
        theNewestActionsAre(action(2, 12, "PENDING", NOON.plusMinutes(5), MEI_LING.id(), "IN_PROGRESS"));

        assertThat(service.visibleTo(FARID)).isEmpty();
    }

    @Test
    void aUserIsRefusedByTheServiceItselfEvenForTheirOwnTicket() {
        theNewestActionsAre(action(5, 15, "PENDING", NOON.plusMinutes(5), null, "OPEN"));

        assertThatThrownBy(() -> service.visibleTo(REPORTER)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.visibleTo(null)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(aiActionDao);
    }

    @Test
    void aUserWhoGetsPastTheRouteGuardIsOnRecord() {
        assertThatThrownBy(() -> service.visibleTo(REPORTER)).isInstanceOf(ForbiddenException.class);

        // A fixed code, no entity and no address: the method reads a list and is given none.
        verify(auditService).log(REPORTER.id(), "ACCESS_DENIED", null, null, "ai-actions", null);
        verifyNoMoreInteractions(auditService);
    }

    @Test
    void aRefusedRequestWithNobodySignedInHasNobodyToRecord() {
        assertThatThrownBy(() -> service.visibleTo(null)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(auditService);
    }

    @Test
    void staffWhoReadTheListAreNotRecordedAsRefused() {
        service.visibleTo(FARID);
        service.visibleTo(ADMIN);

        verifyNoInteractions(auditService);
    }

    @Test
    void theOrderOfTheDaoIsKeptAndOnlyTheFixedNumberIsRead() {
        theNewestActionsAre(
                action(9, 15, "PENDING", NOON.plusMinutes(5), null, "OPEN"),
                action(7, 15, "PENDING", NOON.plusMinutes(5), null, "OPEN"),
                action(8, 15, "PENDING", NOON.plusMinutes(5), null, "OPEN"));

        assertThat(service.visibleTo(ADMIN)).extracting(AiActionRow::id).containsExactly(9L, 7L, 8L);

        verify(aiActionDao).findRecent(100);
        verifyNoMoreInteractions(aiActionDao);
    }

    // ---- what a row shows ----

    @Test
    void aRowCarriesTheTicketTheTypeTheTimesAndWhoDecided() {
        when(aiActionDao.findRecent(AiActionServiceImpl.RECENT_LIMIT)).thenReturn(List.of(new AiActionRecord(6, 15,
                "LINK_INCIDENT", "EXECUTED", "PHONE", NOON.minusMinutes(20), NOON.minusMinutes(10),
                NOON.minusMinutes(15), NOON.minusMinutes(14), "Farid Rahman", REPORTER.id(), FARID.id(),
                "IN_PROGRESS")));

        assertThat(service.visibleTo(ADMIN)).containsExactly(new AiActionRow(6, 15, "LINK_INCIDENT", "EXECUTED",
                NOON.minusMinutes(20), NOON.minusMinutes(10), "Farid Rahman"));
    }

    @ParameterizedTest
    @CsvSource({
            "PENDING,   -1,  EXPIRED",
            "PENDING,  -600, EXPIRED",
            "PENDING,    0,  PENDING",
            "PENDING,    1,  PENDING",
            "APPROVED,  -1,  APPROVED",
            "REJECTED,  -1,  REJECTED",
            "EXECUTED,  -1,  EXECUTED",
            "EXPIRED,    5,  EXPIRED"})
    void onlyAWaitingActionWhoseTimeRanOutIsShownAsExpired(String stored, int expiresInSeconds, String shown) {
        theNewestActionsAre(action(1, 15, stored, NOON.plusSeconds(expiresInSeconds), null, "OPEN"));

        assertThat(service.visibleTo(ADMIN)).extracting(AiActionRow::status).containsExactly(shown);
    }

    @ParameterizedTest
    @CsvSource({
            "ACKNOWLEDGE,   Acknowledge the alert",
            "ACCEPT,        Accept the ticket",
            "ASSIGN,        Assign the ticket",
            "LINK_INCIDENT, Link to an incident",
            "ADD_NOTE,      Add a note",
            "DELETE_TICKET, Other",
            "<b>x</b>,      Other"})
    void anActionTypeIsShownByItsLabelAndAnUnknownOneNeverAsItIs(String type, String label) {
        assertThat(new AiActionRow(1, 15, type, "PENDING", NOON, NOON, null).actionLabel()).isEqualTo(label);
        assertThat(new AiActionRow(1, 15, null, "PENDING", NOON, NOON, null).actionLabel()).isEqualTo("Other");
    }

    @ParameterizedTest
    @CsvSource({
            "PENDING,  Waiting for approval",
            "APPROVED, Approved",
            "REJECTED, Rejected",
            "EXPIRED,  Expired",
            "EXECUTED, Done",
            "DROPPED,  Unknown"})
    void aStatusIsShownByItsLabel(String status, String label) {
        assertThat(new AiActionRow(1, 15, "ASSIGN", status, NOON, NOON, null).statusLabel()).isEqualTo(label);
        assertThat(new AiActionRow(1, 15, "ASSIGN", null, NOON, NOON, null).statusLabel()).isEqualTo("Unknown");
    }

    // ---- read only ----

    @Test
    void theServiceAndTheDaoOnlyRead() {
        // Before the approval flow exists nothing may approve, reject or run an action.
        assertThat(publicMethods(AiActionService.class)).containsExactly("visibleTo");
        assertThat(publicMethods(AiActionDao.class)).containsExactly("findRecent");
    }

    private static List<String> publicMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName)
                .sorted()
                .toList();
    }
}
