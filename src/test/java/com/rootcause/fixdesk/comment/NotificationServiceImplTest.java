package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.triage.TicketAssignedEvent;
import com.rootcause.fixdesk.workflow.TicketStatusChangedEvent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Notifications with mocked DAOs: a person's own rows only, and who is told about each ticket change. */
class NotificationServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final String TITLE = "Projector will not turn on";
    private static final String DESCRIPTION = "The ceiling projector shows no light at all.";
    private static final String RESOLUTION = "Replaced the lamp and tested the picture.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final NotificationDao dao = mock(NotificationDao.class);
    private final TicketDao ticketDao = mock(TicketDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final NotificationServiceImpl service = new NotificationServiceImpl(dao, ticketDao, audit);

    // ---- fixtures ----

    /** Ticket 7, reported by user 10, with text that must never reach a notification. */
    private static Ticket ticket(String status, Long assigneeId) {
        return new Ticket(TICKET_ID, TITLE, DESCRIPTION, 2, 4, null, OWNER.id(), assigneeId, status, "PENDING",
                null, null, "NONE", false, true, RESOLUTION, null, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", assigneeId == null ? null : "Farid");
    }

    private void stored(String status, Long assigneeId) {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket(status, assigneeId)));
    }

    private void nothingWasSent() {
        verify(dao, never()).insert(anyLong(), any(), any());
    }

    // ---- a person's own list ----

    @Test
    void theListIsTheNewestFiftyOfTheSessionUser() {
        List<NotificationView> mine = List.of(
                new NotificationView(5, 7L, "Work has started on ticket #7.", false, CREATED.plusHours(1)),
                new NotificationView(4, 7L, "Ticket #7 was assigned to a technician.", true, CREATED));
        when(dao.findByUser(OWNER.id(), 50)).thenReturn(mine);

        assertThat(service.listMine(OWNER)).isSameAs(mine);

        verify(dao).findByUser(OWNER.id(), NotificationServiceImpl.LIST_LIMIT);
        verifyNoMoreInteractions(dao);
        verifyNoInteractions(audit);
    }

    // ---- the badge ----

    @Test
    void aUsersBadgeCountsTheirUnreadNotificationsAndNeverTheAlerts() {
        when(dao.countUnread(OWNER.id())).thenReturn(3L);

        assertThat(service.badge(OWNER)).isEqualTo(new LayoutBadge(3, 0));

        verify(dao).countUnread(OWNER.id());
        verify(dao, never()).badgeForStaff(anyLong());
    }

    @Test
    void aStaffBadgeComesFromTheOneStatementWithBothCounts() {
        when(dao.badgeForStaff(TECH.id())).thenReturn(new LayoutBadge(2, 1));
        when(dao.badgeForStaff(ADMIN.id())).thenReturn(new LayoutBadge(0, 1));

        assertThat(service.badge(TECH)).isEqualTo(new LayoutBadge(2, 1));
        assertThat(service.badge(ADMIN)).isEqualTo(new LayoutBadge(0, 1));

        verify(dao, never()).countUnread(anyLong());
    }

    @Test
    void theBadgeIsOneQueryAndIsNeverAudited() {
        service.badge(OWNER);
        service.badge(TECH);

        verify(dao).countUnread(OWNER.id());
        verify(dao).badgeForStaff(TECH.id());
        verifyNoMoreInteractions(dao);
        verifyNoInteractions(audit);
        verifyNoInteractions(ticketDao);
    }

    // ---- mark one as read ----

    @Test
    void markingOnesOwnNotificationSendsTheSessionUsersIdAndIsAudited() {
        when(dao.markRead(5, OWNER.id())).thenReturn(1);

        service.markRead(OWNER, 5, IP);

        verify(dao).markRead(5, OWNER.id());
        verify(audit).log(OWNER.id(), "NOTIFICATION_READ", "NOTIFICATION", 5L, null, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void somebodyElsesNotificationIsNotFoundAndTheAttemptIsAudited() {
        // Notification 5 belongs to user 10: for the technician the UPDATE matches no row.
        when(dao.markRead(5, TECH.id())).thenReturn(0);

        assertThatThrownBy(() -> service.markRead(TECH, 5, IP)).isInstanceOf(NotFoundException.class);

        verify(dao).markRead(5, TECH.id());
        verify(audit).log(TECH.id(), "NOTIFICATION_READ_REFUSED", "NOTIFICATION", 5L, null, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anAdminHasNoMoreRightToSomebodyElsesNotificationThanAnyoneElse() {
        when(dao.markRead(5, ADMIN.id())).thenReturn(0);

        assertThatThrownBy(() -> service.markRead(ADMIN, 5, IP)).isInstanceOf(NotFoundException.class);

        // The id of the admin, never an id from the request, goes into the statement.
        verify(dao).markRead(5, ADMIN.id());
        verify(dao, never()).markRead(5, OWNER.id());
    }

    @Test
    void markReadKeepsTheAuditRowOfARefusal() throws Exception {
        Transactional annotation = NotificationServiceImpl.class
                .getMethod("markRead", SessionUser.class, long.class, String.class)
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.noRollbackFor()).containsExactly(NotFoundException.class);
    }

    // ---- mark all as read ----

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 12})
    void markAllReportsTheCountAndAuditsItAgainstThePerson(int count) {
        when(dao.markAllRead(OWNER.id())).thenReturn(count);

        assertThat(service.markAllRead(OWNER, IP)).isEqualTo(count);

        verify(dao).markAllRead(OWNER.id());
        verify(audit).log(OWNER.id(), "NOTIFICATIONS_READ_ALL", "USER", OWNER.id(), "count=" + count, IP);
        verifyNoMoreInteractions(dao);
    }

    // ---- a comment ----

    @Test
    void aCommentByTheReporterTellsTheAssigneeWithTheAuthorsNameAndNoCommentText() {
        service.notifyComment(ticket("IN_PROGRESS", TECH.id()), OWNER);

        verify(dao).insert(TECH.id(), TICKET_ID, "Aina commented on ticket #7.");
        verifyNoMoreInteractions(dao);
        // The ticket was handed in: nothing is read again and nothing is audited.
        verifyNoInteractions(ticketDao);
        verifyNoInteractions(audit);
    }

    @Test
    void aCommentByAnAdminTellsTheReporterAndTheAssignee() {
        service.notifyComment(ticket("IN_PROGRESS", TECH.id()), ADMIN);

        InOrder order = inOrder(dao);
        order.verify(dao).insert(OWNER.id(), TICKET_ID, "Admin commented on ticket #7.");
        order.verify(dao).insert(TECH.id(), TICKET_ID, "Admin commented on ticket #7.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void aCommentByTheReporterOnAnUnassignedTicketTellsNobody() {
        service.notifyComment(ticket("OPEN", null), OWNER);

        nothingWasSent();
    }

    @Test
    void theCommentNotificationJoinsTheTransactionOfTheComment() throws Exception {
        Transactional annotation = NotificationServiceImpl.class
                .getMethod("notifyComment", Ticket.class, SessionUser.class).getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRED);
    }

    // ---- status changes ----

    @Test
    void aStartByTheTechnicianTellsTheReporter() {
        stored("IN_PROGRESS", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", TECH.id()));

        verify(dao).insert(OWNER.id(), TICKET_ID, "Work has started on ticket #7.");
        verifyNoMoreInteractions(dao);
        verifyNoInteractions(audit);
    }

    @Test
    void aStartByAnAdminTellsTheReporterAndTheAssignedTechnician() {
        stored("IN_PROGRESS", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", ADMIN.id()));

        verify(dao).insert(OWNER.id(), TICKET_ID, "Work has started on ticket #7.");
        verify(dao).insert(TECH.id(), TICKET_ID, "Work has started on ticket #7.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void aResolveTellsTheReporterToConfirmOrReopen() {
        stored("RESOLVED", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "IN_PROGRESS", "RESOLVED", TECH.id()));

        verify(dao).insert(OWNER.id(), TICKET_ID, "Ticket #7 was resolved. Please confirm the fix or reopen it.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void aConfirmedFixTellsTheAssigneeThatTheReporterConfirmed() {
        stored("CLOSED", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED", OWNER.id()));

        verify(dao).insert(TECH.id(), TICKET_ID, "The reporter confirmed the fix for ticket #7.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void aCloseByAnAdminTellsTheReporterAndTheAssigneeThatItWasClosed() {
        stored("CLOSED", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED", ADMIN.id()));

        verify(dao).insert(OWNER.id(), TICKET_ID, "Ticket #7 was closed.");
        verify(dao).insert(TECH.id(), TICKET_ID, "Ticket #7 was closed.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void aReopenTellsTheAssignee() {
        stored("IN_PROGRESS", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "IN_PROGRESS", OWNER.id()));

        verify(dao).insert(TECH.id(), TICKET_ID, "Ticket #7 was reopened by the reporter.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void aChangeThatIsNotInTheTableOrATicketThatIsGoneSendsNothing() {
        stored("CANCELLED", TECH.id());
        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "CANCELLED", OWNER.id()));

        when(ticketDao.findById(99)).thenReturn(Optional.empty());
        service.notifyStatusChanged(new TicketStatusChangedEvent(99, "OPEN", "IN_PROGRESS", TECH.id()));
        service.notifyAssigned(new TicketAssignedEvent(99, TECH.id(), ADMIN.id()));

        nothingWasSent();
    }

    // ---- assigned and cancelled ----

    @Test
    void anAssignmentTellsTheTechnicianAndTheReporterInDifferentWords() {
        stored("OPEN", TECH.id());

        service.notifyAssigned(new TicketAssignedEvent(TICKET_ID, TECH.id(), ADMIN.id()));

        verify(dao).insert(TECH.id(), TICKET_ID, "Ticket #7 was assigned to you.");
        verify(dao).insert(OWNER.id(), TICKET_ID, "Ticket #7 was assigned to a technician.");
        verifyNoMoreInteractions(dao);
        verifyNoInteractions(audit);
    }

    @Test
    void aCancelTellsTheAssignedTechnicianAndNobodyWhenThereIsNone() {
        service.notifyCancelled(new TicketCancelledEvent(TICKET_ID, OWNER.id(), "IN_PROGRESS", TECH.id()));

        verify(dao).insert(TECH.id(), TICKET_ID, "Ticket #7 was cancelled by the reporter.");
        verifyNoMoreInteractions(dao);

        service.notifyCancelled(new TicketCancelledEvent(8, OWNER.id(), "OPEN", null));

        verifyNoMoreInteractions(dao);
    }

    // ---- a start that was overtaken in the same transaction ----

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED", "CANCELLED", "OPEN"})
    void workHasStartedIsNotSentOnceTheTicketIsNoLongerInProgress(String statusNow) {
        // An incident that was resolved started and resolved the ticket in one transaction.
        stored(statusNow, TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", ADMIN.id()));

        nothingWasSent();
        verifyNoInteractions(audit);
    }

    @Test
    void anIncidentThatStartsAndResolvesATicketAtOnceTellsTheReporterOnceAndTheAssigneeNothing() {
        stored("RESOLVED", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", ADMIN.id()));
        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "IN_PROGRESS", "RESOLVED", ADMIN.id()));

        verify(dao).insert(OWNER.id(), TICKET_ID, "Ticket #7 was resolved. Please confirm the fix or reopen it.");
        verifyNoMoreInteractions(dao);
    }

    @Test
    void onlyTheStartIsHeldBackTheOtherChangesAreSentWhateverTheTicketIsNow() {
        // A reopen arrives while the ticket is already resolved again: it is still told.
        stored("RESOLVED", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "IN_PROGRESS", OWNER.id()));

        verify(dao).insert(TECH.id(), TICKET_ID, "Ticket #7 was reopened by the reporter.");
        verifyNoMoreInteractions(dao);
    }

    // ---- no ticket text, no duplicates, own transaction ----

    @Test
    void noNotificationEverHoldsTheTitleTheDescriptionOrTheResolutionNote() {
        stored("RESOLVED", TECH.id());

        service.notifyComment(ticket("IN_PROGRESS", TECH.id()), ADMIN);
        service.notifyAssigned(new TicketAssignedEvent(TICKET_ID, TECH.id(), ADMIN.id()));
        // "Work has started" is only sent while the ticket is still in progress.
        stored("IN_PROGRESS", TECH.id());
        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS", ADMIN.id()));
        stored("RESOLVED", TECH.id());
        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "IN_PROGRESS", "RESOLVED", ADMIN.id()));
        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED", ADMIN.id()));
        service.notifyCancelled(new TicketCancelledEvent(TICKET_ID, OWNER.id(), "IN_PROGRESS", TECH.id()));

        ArgumentCaptor<String> messages = ArgumentCaptor.forClass(String.class);
        verify(dao, atLeast(8)).insert(anyLong(), any(), messages.capture());
        assertThat(messages.getAllValues()).allSatisfy(message -> assertThat(message)
                .contains("#7").doesNotContain("Projector").doesNotContain("ceiling").doesNotContain("lamp")
                .hasSizeLessThanOrEqualTo(255));
    }

    @Test
    void oneEventGivesEachPersonAtMostOneNotification() {
        stored("CLOSED", TECH.id());

        service.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED", ADMIN.id()));

        ArgumentCaptor<Long> recipients = ArgumentCaptor.forClass(Long.class);
        verify(dao, times(2)).insert(recipients.capture(), any(), anyString());
        assertThat(recipients.getAllValues()).doesNotHaveDuplicates().doesNotContain(ADMIN.id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"notifyStatusChanged", "notifyAssigned", "notifyCancelled"})
    void theEventMethodsOpenTheirOwnTransactionBecauseTheyRunAfterTheCommit(String name) {
        Transactional annotation = Arrays.stream(NotificationServiceImpl.class.getMethods())
                .filter(method -> method.getName().equals(name)).findFirst().orElseThrow()
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }
}
