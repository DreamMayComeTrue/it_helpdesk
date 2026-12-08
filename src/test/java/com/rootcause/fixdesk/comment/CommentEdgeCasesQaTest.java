package com.rootcause.fixdesk.comment;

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

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketCancelledEvent;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.triage.TicketAssignedEvent;
import com.rootcause.fixdesk.user.UserDao;
import com.rootcause.fixdesk.workflow.TicketStatusChangedEvent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Edge cases of Module 5 that the main tests leave out: odd comment text, the
 * rate limit boundary, unusual ids, notification recipient corners, escalation
 * contact corners and the alert row and badge helpers. Mocked DAOs, fixed clock.
 */
class CommentEdgeCasesQaTest {

    private static final String IP = "10.0.0.9";
    private static final long TICKET_ID = 7;
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);
    private static final String EMOJI = "😀";

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CommentDao commentDao = mock(CommentDao.class);
    private final NotificationDao notificationDao = mock(NotificationDao.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final EscalationDao escalationDao = mock(EscalationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());

    private final CommentServiceImpl comments = new CommentServiceImpl(ticketDao, commentDao, mock(UserDao.class),
            notifications, new OwnershipChecker(), audit, clock);
    private final NotificationServiceImpl notificationService = new NotificationServiceImpl(notificationDao,
            ticketDao, audit);
    // The real starter, so a start goes all the way to the mocked DAOs.
    private final EscalationServiceImpl escalations = new EscalationServiceImpl(escalationDao,
            new EscalationStarterImpl(escalationDao, notificationDao, audit, clock), audit, clock);

    private static Ticket ticket(TicketStatus status, Long assigneeId) {
        return new Ticket(TICKET_ID, "Title", "Description", 2, 4, null, OWNER.id(), assigneeId, status.name(),
                "PENDING", null, null, "NONE", false, true, null, null, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", assigneeId == null ? null : "Farid");
    }

    private Ticket stored(TicketStatus status, Long assigneeId) {
        Ticket t = ticket(status, assigneeId);
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(t));
        return t;
    }

    // ---- comment text ----

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\n\n\n", "\r\n\r\n", " \t \n ", "\r"})
    void aCommentOfOnlyLineBreaksAndSpacesIsRefusedAndNothingIsWritten(String body) {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID, body, IP))
                .isInstanceOf(IllegalArgumentException.class);

        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(audit, notifications);
    }

    /** QA-2: a no-break space is not white space for trim(); such a comment used to be saved. */
    @ParameterizedTest
    @ValueSource(strings = {"\u00A0", "\u00A0\u00A0\u00A0", "\u3000", "\u200B", "\u00A0 \u3000\n\u200B"})
    void aCommentOfOnlyNoBreakIdeographicOrZeroWidthSpacesIsRefusedAndNothingIsWritten(String body) {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID, body, IP))
                .isInstanceOf(IllegalArgumentException.class);

        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void emojiCountAsTwoCharactersLikeTheBrowserMaxlengthSo1000FitAnd1000PlusOneLetterDoNot() {
        stored(TicketStatus.OPEN, null);
        String thousand = EMOJI.repeat(1000);
        when(commentDao.insert(TICKET_ID, OWNER.id(), thousand)).thenReturn(5L);

        assertThat(comments.add(OWNER, TICKET_ID, thousand, IP)).isEqualTo(5L);
        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID, thousand + "a", IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(commentDao, times(1)).insert(anyLong(), anyLong(), any());
    }

    @Test
    void surroundingSpacesAndLineBreaksDoNotCountTowardsTheLimitAndAreNotStored() {
        stored(TicketStatus.OPEN, null);
        String exact = "w".repeat(2000);
        when(commentDao.insert(TICKET_ID, OWNER.id(), exact)).thenReturn(6L);

        comments.add(OWNER, TICKET_ID, "  \n" + exact + "\n  ", IP);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), exact);
    }

    @Test
    void aVeryLongSingleWordAndHostileTextAreStoredAsTheyCame() {
        stored(TicketStatus.OPEN, null);
        String text = "<script>alert(1)</script>" + "x".repeat(1900) + "'; DROP TABLE comments; --";
        when(commentDao.insert(TICKET_ID, OWNER.id(), text)).thenReturn(8L);

        comments.add(OWNER, TICKET_ID, text, IP);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), text);
        verify(audit).log(OWNER.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=8", IP);
    }

    // ---- state and the rate limit ----

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS", "RESOLVED"})
    void theReporterAndAnAdminMayCommentWhileTheTicketIsNotFinal(TicketStatus status) {
        stored(status, TECH.id());

        comments.add(OWNER, TICKET_ID, "Still broken", IP);
        comments.add(ADMIN, TICKET_ID, "Looking", IP);
        comments.add(TECH, TICKET_ID, "On my way", IP);

        verify(commentDao, times(3)).insert(eq(TICKET_ID), anyLong(), anyString());
    }

    @Test
    void theLimitLooksBackExactlyOneMinuteByTheClockAndTheFifthCommentStillPasses() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(4);

        comments.add(OWNER, TICKET_ID, "fifth", IP);

        verify(commentDao).countByUserSince(OWNER.id(), LocalDateTime.of(2026, 12, 1, 10, 29));
        verify(commentDao).insert(TICKET_ID, OWNER.id(), "fifth");
    }

    @Test
    void aClosedTicketAnswersClosedBeforeTheRateLimitIsCountedOrAudited() {
        stored(TicketStatus.CLOSED, TECH.id());

        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID, "hello", IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TICKET_CLOSED);

        verify(commentDao, never()).countByUserSince(anyLong(), any());
        verifyNoInteractions(audit);
    }

    @Test
    void aTicketThatTurnedClosedBetweenThePageAndThePostIsRefused() {
        // The page was rendered while the ticket was RESOLVED; it is CLOSED by the time of the POST.
        stored(TicketStatus.RESOLVED, TECH.id());
        assertThat(comments.panel(OWNER, TICKET_ID, IP).canPost()).isTrue();
        stored(TicketStatus.CLOSED, TECH.id());

        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID, "late", IP))
                .isInstanceOf(CommentRefusedException.class);
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE, Long.MIN_VALUE})
    void anImpossibleTicketIdIsNotFoundForThePanelAndThePostWithoutAudit(long id) {
        when(ticketDao.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> comments.panel(OWNER, id, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> comments.add(OWNER, id, "x", IP)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(audit, commentDao);
    }

    // ---- notifications ----

    @Test
    void aConfirmByTheReporterOnATicketWithoutAssigneeNotifiesNobody() {
        stored(TicketStatus.CLOSED, null);

        notificationService.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "RESOLVED", "CLOSED",
                OWNER.id()));

        verifyNoInteractions(notificationDao);
    }

    @Test
    void anAdminWhoIsAlsoTheAssigneeIsNeverToldAboutTheirOwnStartAndTheReporterOnce() {
        stored(TicketStatus.IN_PROGRESS, ADMIN.id());

        notificationService.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS",
                ADMIN.id()));

        verify(notificationDao, times(1)).insert(OWNER.id(), TICKET_ID, "Work has started on ticket #7.");
        verify(notificationDao, never()).insert(eq(ADMIN.id()), any(), anyString());
    }

    @Test
    void anAdminWhoIsTheAssigneeCommentingTellsOnlyTheReporter() {
        Ticket t = ticket(TicketStatus.IN_PROGRESS, ADMIN.id());

        notificationService.notifyComment(t, ADMIN);

        verify(notificationDao, times(1)).insert(OWNER.id(), TICKET_ID, "Admin commented on ticket #7.");
        verify(notificationDao, times(1)).insert(anyLong(), any(), anyString());
    }

    @Test
    void aCancelWithoutAssigneeNotifiesNobodyAndWithOneTellsOnlyThem() {
        notificationService.notifyCancelled(new TicketCancelledEvent(TICKET_ID, OWNER.id(), "OPEN", null));
        verifyNoInteractions(notificationDao);

        notificationService.notifyCancelled(new TicketCancelledEvent(TICKET_ID, OWNER.id(), "IN_PROGRESS",
                TECH.id()));
        verify(notificationDao).insert(TECH.id(), TICKET_ID, "Ticket #7 was cancelled by the reporter.");
        verify(notificationDao, times(1)).insert(anyLong(), any(), anyString());
    }

    @Test
    void anAssignmentByAnAdminWithNoEarlierAssigneeTellsTechnicianAndReporterOnceEach() {
        stored(TicketStatus.OPEN, TECH.id());

        notificationService.notifyAssigned(new TicketAssignedEvent(TICKET_ID, TECH.id(), ADMIN.id()));

        verify(notificationDao).insert(TECH.id(), TICKET_ID, "Ticket #7 was assigned to you.");
        verify(notificationDao).insert(OWNER.id(), TICKET_ID, "Ticket #7 was assigned to a technician.");
        verify(notificationDao, times(2)).insert(anyLong(), any(), anyString());
    }

    @ParameterizedTest
    @CsvSource({"OPEN, CANCELLED", "IN_PROGRESS, CANCELLED", "IN_PROGRESS, OPEN", "CLOSED, OPEN",
            "OPEN, RESOLVED", "OPEN, OPEN"})
    void aStatusChangeOutsideTheTableNotifiesNobody(String from, String to) {
        stored(TicketStatus.valueOf(to), TECH.id());

        notificationService.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, from, to, ADMIN.id()));

        verifyNoInteractions(notificationDao);
    }

    /**
     * QA-1: resolving an incident starts an OPEN ticket and resolves it in one transaction, and
     * StatusServiceImpl publishes one event for each step. Both arrive after the commit, when
     * the ticket is RESOLVED already: "work has started" is left out, so the reporter gets one
     * notification, as plan section 3 says.
     */
    @Test
    void anIncidentResolveOfAnOpenTicketGivesTheReporterOneNotification() {
        stored(TicketStatus.RESOLVED, ADMIN.id());

        notificationService.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "OPEN", "IN_PROGRESS",
                ADMIN.id()));
        notificationService.notifyStatusChanged(new TicketStatusChangedEvent(TICKET_ID, "IN_PROGRESS", "RESOLVED",
                ADMIN.id()));

        verify(notificationDao, times(1)).insert(eq(OWNER.id()), eq(TICKET_ID), anyString());
        verify(notificationDao).insert(OWNER.id(), TICKET_ID,
                "Ticket #7 was resolved. Please confirm the fix or reopen it.");
        verify(notificationDao, times(1)).insert(anyLong(), any(), anyString());
    }

    @Test
    void aVeryLongAuthorNameIsCutSoTheMessageFitsTheColumn() {
        Ticket t = ticket(TicketStatus.OPEN, TECH.id());
        SessionUser longName = new SessionUser(TECH.id(), "N".repeat(300), Role.TECHNICIAN);

        notificationService.notifyComment(t, longName);

        verify(notificationDao).insert(eq(OWNER.id()), eq(TICKET_ID),
                org.mockito.ArgumentMatchers.argThat(m -> m.length() <= 255 && m.startsWith("N".repeat(100) + " ")));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE})
    void markingAnImpossibleNotificationIdIsNotFoundAndAudited(long id) {
        when(notificationDao.markRead(id, OWNER.id())).thenReturn(0);

        assertThatThrownBy(() -> notificationService.markRead(OWNER, id, IP)).isInstanceOf(NotFoundException.class);

        verify(audit).log(OWNER.id(), "NOTIFICATION_READ_REFUSED", "NOTIFICATION", id, null, IP);
    }

    @Test
    void markAllWithNothingUnreadIsStillAuditedWithZero() {
        when(notificationDao.markAllRead(OWNER.id())).thenReturn(0);

        assertThat(notificationService.markAllRead(OWNER, IP)).isZero();

        verify(audit).log(OWNER.id(), "NOTIFICATIONS_READ_ALL", "USER", OWNER.id(), "count=0", IP);
    }

    // ---- escalation contacts ----

    private void urgentTicket(String level) {
        when(escalationDao.lockTicket(TICKET_ID)).thenReturn(Optional.of(new TicketUrgencyState(TICKET_ID, "OPEN",
                level)));
        when(escalationDao.exists(TICKET_ID, level)).thenReturn(false);
    }

    @Test
    void accessCriticalWithATechnicianButNoAdminOnDutyAlertsTheTechnicianOnlyAndDoesNotFallBack() {
        urgentTicket("ACCESS_CRITICAL");
        when(escalationDao.firstOnDuty("TECHNICIAN")).thenReturn(Optional.of(TECH.id()));
        when(escalationDao.firstOnDuty("ADMIN")).thenReturn(Optional.empty());

        escalations.start(TICKET_ID, "ACCESS_CRITICAL", false);

        verify(escalationDao).insertStep(TICKET_ID, "ACCESS_CRITICAL", 1, TECH.id(), "IN_APP", NOW);
        verify(escalationDao, times(1)).insertStep(anyLong(), anyString(), org.mockito.ArgumentMatchers.anyInt(),
                any(), anyString(), any());
        verify(escalationDao, never()).activeAdmins();
        verify(notificationDao).insert(TECH.id(), TICKET_ID,
                "Urgent: ticket #7 needs attention now (access critical).");
        verify(audit, never()).log(any(), eq("ESCALATION_NO_STAFF_ON_DUTY"), any(), any(), any(), any());
    }

    @Test
    void lifeSafetyWithNoTechnicianOnDutyGoesToEveryActiveAdminAndNeverAsksForTheAdminOnDuty() {
        urgentTicket("LIFE_SAFETY");
        when(escalationDao.firstOnDuty("TECHNICIAN")).thenReturn(Optional.empty());
        when(escalationDao.activeAdmins()).thenReturn(List.of(1L, 9L));

        escalations.start(TICKET_ID, "LIFE_SAFETY", true);

        verify(escalationDao, never()).firstOnDuty("ADMIN");
        verify(escalationDao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, 1L, "IN_APP", NOW);
        verify(escalationDao).insertStep(TICKET_ID, "LIFE_SAFETY", 1, 9L, "IN_APP", NOW);
        verify(audit).log(null, "ESCALATION_NO_STAFF_ON_DUTY", "TICKET", TICKET_ID, "level=LIFE_SAFETY admins=2",
                null);
        verify(audit).log(null, "ESCALATION_STARTED", "TICKET", TICKET_ID,
                "level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=2", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"life_safety", "NONE", "", " LIFE_SAFETY"})
    void aLevelOutsideTheTwoCodesNeverTouchesTheDatabase(String level) {
        escalations.start(TICKET_ID, level, true);
        escalations.start(TICKET_ID, null, true);

        verifyNoInteractions(escalationDao, notificationDao, audit);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE})
    void acknowledgingAnImpossibleIdIsNotFoundAndChangesNothing(long id) {
        when(escalationDao.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> escalations.acknowledge(TECH, id, IP)).isInstanceOf(NotFoundException.class);

        verify(escalationDao, never()).acknowledgeTicket(anyLong(), anyLong(), any());
        verifyNoInteractions(audit);
    }

    @Test
    void aUserIsRefusedBeforeTheEscalationIsLookedUp() {
        assertThatThrownBy(() -> escalations.acknowledge(OWNER, 3, IP)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(escalationDao);
    }

    // ---- alert rows and the badge ----

    @ParameterizedTest
    @CsvSource({"OPEN, true", "IN_PROGRESS, true", "RESOLVED, false", "CLOSED, false", "CANCELLED, false"})
    void anUnacknowledgedAlertWaitsOnlyWhileTheTicketIsActive(String status, boolean waits) {
        AlertRow row = new AlertRow(1, TICKET_ID, "LIFE_SAFETY", 1, "IN_APP", NOW, null, null, null, status,
                "Block A", "Lift");

        assertThat(row.waiting()).isEqualTo(waits);
        assertThat(row.ticketStatusLabel()).isNotBlank();
        assertThat(row.locationLabel()).isEqualTo("Block A - Lift");
    }

    @Test
    void theAlertsPageSplitsWaitingAndRecentAndAnEmptyPageIsEmpty() {
        AlertRow open = new AlertRow(2, 8, "ACCESS_CRITICAL", 1, "IN_APP", NOW, null, null, null, "OPEN", "B", "L");
        AlertRow done = new AlertRow(1, 7, "LIFE_SAFETY", 1, "IN_APP", NOW, "Farid", NOW, "Admin", "OPEN", "B", "L");
        // Two reads: the waiting rows are no longer picked out of the newest hundred.
        when(escalationDao.waiting(200)).thenReturn(List.of(open));
        when(escalationDao.recent(100)).thenReturn(List.of(done));

        AlertsView view = escalations.alerts(TECH, IP);

        assertThat(view.waiting()).containsExactly(open);
        assertThat(view.recent()).containsExactly(done);
        assertThat(view.moreWaiting()).isZero();
        assertThat(new AlertsView(List.of(), List.of()).empty()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"0, 0", "1, 1", "99, 99", "100, 99+", "9223372036854775807, 99+"})
    void theBellLabelAtItsBoundaries(long unread, String label) {
        assertThat(new LayoutBadge(unread, 0).unreadLabel()).isEqualTo(label);
    }
}
