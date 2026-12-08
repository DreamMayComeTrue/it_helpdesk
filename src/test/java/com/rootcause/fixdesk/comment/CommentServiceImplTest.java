package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The comment rules with mocked DAOs, the real ownership rule and a fixed clock. */
class CommentServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final String TITLE = "Projector will not turn on";
    private static final String DESCRIPTION = "The ceiling projector shows no light at all.";
    private static final String BODY = "I tried the other remote and it still shows nothing.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser OTHER_USER = new SessionUser(11, "Daniel", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CommentDao commentDao = mock(CommentDao.class);
    private final UserDao userDao = mock(UserDao.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final AuditService audit = mock(AuditService.class);
    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
    private final CommentServiceImpl service = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
            new OwnershipChecker(), audit, clock);

    // ---- fixtures ----

    /** Ticket 7, reported by user 10. */
    private static Ticket ticket(TicketStatus status, Long assigneeId) {
        return new Ticket(TICKET_ID, TITLE, DESCRIPTION, 2, 4, null, OWNER.id(), assigneeId, status.name(),
                "PENDING", null, null, "NONE", false, true, null, null, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", assigneeId == null ? null : "Farid");
    }

    private Ticket stored(TicketStatus status, Long assigneeId) {
        Ticket ticket = ticket(status, assigneeId);
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        return ticket;
    }

    private void nothingWasInserted() {
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(notifications);
    }

    private void onlyTheDenialWasAudited(SessionUser who, String attempt) {
        verify(audit).log(who.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, attempt, IP);
        verifyNoMoreInteractions(audit);
    }

    // ---- panel: who may read, and who gets the form ----

    @Test
    void theReporterGetsTheThreadOldestFirstAndMayPost() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());
        List<CommentView> thread = List.of(
                new CommentView(1, "Aina", "USER", "It is still dark.", CREATED.plusMinutes(5)),
                new CommentView(2, "Farid", "TECHNICIAN", "On my way.", CREATED.plusMinutes(9)));
        when(commentDao.findByTicket(TICKET_ID, 200)).thenReturn(thread);

        CommentPanel panel = service.panel(OWNER, TICKET_ID, IP);

        assertThat(panel.ticketId()).isEqualTo(TICKET_ID);
        assertThat(panel.comments()).isSameAs(thread);
        assertThat(panel.canPost()).isTrue();
        assertThat(panel.notAllowedReason()).isNull();
        verifyNoInteractions(audit);
    }

    @Test
    void theAssigneeAndAnAdminMayPostToo() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());

        assertThat(service.panel(TECH, TICKET_ID, IP).canPost()).isTrue();
        assertThat(service.panel(ADMIN, TICKET_ID, IP).canPost()).isTrue();
        verify(commentDao, org.mockito.Mockito.times(2)).findByTicket(TICKET_ID, CommentServiceImpl.THREAD_LIMIT);
    }

    @Test
    void aTechnicianLookingAtAnUnassignedOpenTicketReadsTheThreadButGetsNoForm() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.findByTicket(TICKET_ID, 200)).thenReturn(List.of(
                new CommentView(1, "Aina", "USER", "It is still dark.", CREATED)));

        CommentPanel panel = service.panel(TECH, TICKET_ID, IP);

        assertThat(panel.comments()).hasSize(1);
        assertThat(panel.canPost()).isFalse();
        assertThat(panel.notAllowedReason()).isEqualTo("not yours");
        verifyNoInteractions(audit);
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"CLOSED", "CANCELLED"})
    void aClosedOrCancelledTicketShowsTheThreadWithoutTheForm(TicketStatus status) {
        stored(status, TECH.id());

        for (SessionUser viewer : List.of(OWNER, TECH, ADMIN)) {
            CommentPanel panel = service.panel(viewer, TICKET_ID, IP);
            assertThat(panel.canPost()).as(viewer.name()).isFalse();
            assertThat(panel.notAllowedReason()).isEqualTo("closed");
        }
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"OPEN", "IN_PROGRESS", "RESOLVED"})
    void aTicketThatIsNotFinalTakesComments(TicketStatus status) {
        stored(status, TECH.id());

        assertThat(service.panel(OWNER, TICKET_ID, IP).canPost()).isTrue();
    }

    @Test
    void panelRefusesStranger() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());

        assertThatThrownBy(() -> service.panel(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.panel(OTHER_TECH, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        verify(audit).log(OTHER_USER.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comments", IP);
        verify(audit).log(OTHER_TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comments", IP);
        // Not one comment is read for somebody who may not open the ticket.
        verify(commentDao, never()).findByTicket(anyLong(), anyInt());
    }

    @Test
    void anotherUserNeverSeesTheThreadOfAnUnassignedOpenTicketEither() {
        // The shared-queue rule is for technicians only.
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.panel(OTHER_USER, TICKET_ID, IP)).isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_USER, "comments");
        verifyNoInteractions(commentDao);
    }

    @Test
    void aTicketThatDoesNotExistIsNotFoundForThePanelAndForAPost() {
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.panel(OWNER, 99, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.add(OWNER, 99, BODY, IP)).isInstanceOf(NotFoundException.class);

        verifyNoInteractions(commentDao);
        verifyNoInteractions(audit);
        verifyNoInteractions(notifications);
    }

    // ---- add: the access matrix ----

    @Test
    void aValidCommentIsSavedTrimmedAuditedWithItsIdOnlyAndThenNotified() {
        Ticket ticket = stored(TicketStatus.IN_PROGRESS, TECH.id());
        when(commentDao.insert(TICKET_ID, OWNER.id(), BODY)).thenReturn(31L);

        long id = service.add(OWNER, TICKET_ID, "  " + BODY + "\n ", IP);

        assertThat(id).isEqualTo(31L);
        InOrder order = inOrder(commentDao, audit, notifications);
        order.verify(commentDao).countByUserSince(OWNER.id(), NOW.minusMinutes(1));
        order.verify(commentDao).insert(TICKET_ID, OWNER.id(), BODY);
        order.verify(audit).log(OWNER.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=31", IP);
        order.verify(notifications).notifyComment(ticket, OWNER);
        verifyNoMoreInteractions(audit);
        verifyNoMoreInteractions(notifications);
    }

    @Test
    void theAssigneeAndAnAdminCanCommentToo() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(32L, 33L);

        assertThat(service.add(TECH, TICKET_ID, BODY, IP)).isEqualTo(32L);
        assertThat(service.add(ADMIN, TICKET_ID, BODY, IP)).isEqualTo(33L);

        verify(commentDao).insert(TICKET_ID, TECH.id(), BODY);
        verify(commentDao).insert(TICKET_ID, ADMIN.id(), BODY);
        verify(audit).log(TECH.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=32", IP);
        verify(audit).log(ADMIN.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=33", IP);
    }

    @Test
    void aStrangerIsRefusedAuditedAndNothingIsInserted() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());

        assertThatThrownBy(() -> service.add(OTHER_USER, TICKET_ID, BODY, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_USER, "comment");
        nothingWasInserted();
    }

    @Test
    void anotherTechnicianIsRefusedOnATicketInProgress() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());

        assertThatThrownBy(() -> service.add(OTHER_TECH, TICKET_ID, BODY, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_TECH, "comment");
        nothingWasInserted();
    }

    @Test
    void aTechnicianWhoMayOnlyViewAnUnassignedOpenTicketCannotPost() {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.add(TECH, TICKET_ID, BODY, IP)).isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(TECH, "comment");
        nothingWasInserted();
    }

    @Test
    void theAccessCheckComesBeforeEveryOtherAnswer() {
        // A stranger learns nothing about the status, the length rule or the rate limit.
        stored(TicketStatus.CLOSED, TECH.id());

        assertThatThrownBy(() -> service.add(OTHER_USER, TICKET_ID, "", IP)).isInstanceOf(ForbiddenException.class);

        verify(commentDao, never()).countByUserSince(anyLong(), any());
        nothingWasInserted();
    }

    // ---- add: status, length, rate ----

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"CLOSED", "CANCELLED"})
    void aCommentOnAClosedOrCancelledTicketIsRefusedWithTheFixedSentence(TicketStatus status) {
        stored(status, TECH.id());

        for (SessionUser actor : List.of(OWNER, TECH, ADMIN)) {
            assertThatThrownBy(() -> service.add(actor, TICKET_ID, BODY, IP))
                    .isInstanceOf(CommentRefusedException.class)
                    .hasMessage("This ticket is closed, so new comments are not accepted.");
        }

        nothingWasInserted();
        verifyNoInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t "})
    void aBlankCommentIsRefused(String body) {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, body, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasInserted();
        verifyNoInteractions(audit);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u00A0", "\u3000", "\u200B", "\uFEFF", "\u2003", "\u00A0\u3000\u200B", " \u00A0\n\u200B\t"})
    void aCommentOfOnlyUnicodeSpacesIsRefused(String body) {
        // No-break, ideographic, zero-width and em spaces: trim() and isBlank() alone would let some pass.
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, body, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasInserted();
        verify(commentDao, never()).countByUserSince(anyLong(), any());
        verifyNoInteractions(audit);
    }

    @Test
    void unicodeSpacesAroundACommentAreNotStoredAndTheOnesInsideItAre() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(44L);

        service.add(OWNER, TICKET_ID, "\u00A0\u3000Still\u00A0dark.\u200B\n", IP);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), "Still\u00A0dark.");
    }

    @Test
    void aMissingCommentIsRefused() {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, null, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasInserted();
    }

    @Test
    void aCommentOf2000CharactersIsSavedAndOneOf2001IsRefused() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(40L);

        service.add(OWNER, TICKET_ID, "x".repeat(2000), IP);
        // Spaces around the text do not count.
        service.add(OWNER, TICKET_ID, "  " + "y".repeat(2000) + "  ", IP);
        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, "z".repeat(2001), IP))
                .isInstanceOf(IllegalArgumentException.class);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), "x".repeat(2000));
        verify(commentDao).insert(TICKET_ID, OWNER.id(), "y".repeat(2000));
        verify(commentDao, never()).insert(TICKET_ID, OWNER.id(), "z".repeat(2001));
    }

    @Test
    void theRefusalOfATooLongCommentNeverRepeatsItsText() {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, "secret ".repeat(400), IP))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret");
    }

    @Test
    void theFifthCommentInAMinuteIsStillSaved() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(4);
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(41L);

        assertThat(service.add(OWNER, TICKET_ID, BODY, IP)).isEqualTo(41L);
    }

    @Test
    void sixthCommentInAMinuteRefused() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(5);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage("You are posting too fast. Wait a minute and try again.");

        verify(audit).log(OWNER.id(), "COMMENT_RATE_LIMITED", "TICKET", TICKET_ID, "limit=5/min", IP);
        verifyNoMoreInteractions(audit);
        nothingWasInserted();
    }

    @Test
    void theLimitCountsThePersonNotTheTicket() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.countByUserSince(ADMIN.id(), NOW.minusMinutes(1))).thenReturn(9);
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(42L);

        // The admin is over the limit; the reporter of the same ticket is not.
        assertThatThrownBy(() -> service.add(ADMIN, TICKET_ID, BODY, IP)).isInstanceOf(CommentRefusedException.class);
        assertThat(service.add(OWNER, TICKET_ID, BODY, IP)).isEqualTo(42L);
    }

    // ---- two posts of one person at the same moment ----

    @Test
    void theAuthorsRowIsLockedBeforeTheTicketIsReadTheCommentsAreCountedAndTheCommentIsInserted() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(45L);

        service.add(OWNER, TICKET_ID, BODY, IP);

        // Whoever holds the lock has counted and inserted before the next post of that person counts.
        InOrder order = inOrder(userDao, ticketDao, commentDao);
        order.verify(userDao).lockById(OWNER.id());
        order.verify(ticketDao).findById(TICKET_ID);
        order.verify(commentDao).countByUserSince(OWNER.id(), NOW.minusMinutes(1));
        order.verify(commentDao).insert(TICKET_ID, OWNER.id(), BODY);
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void theLockIsOnTheAuthorAndNeverOnAnybodyElse() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(46L);

        service.add(TECH, TICKET_ID, BODY, IP);

        verify(userDao).lockById(TECH.id());
        verifyNoMoreInteractions(userDao);
    }

    @Test
    void aTicketThatWasClosedWhileThePostWaitedForTheLockTakesNoComment() {
        // The ticket is read after the lock is given, so what happened during the wait is seen.
        stored(TicketStatus.RESOLVED, TECH.id());
        doAnswer(invocation -> stored(TicketStatus.CLOSED, TECH.id())).when(userDao).lockById(OWNER.id());

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TICKET_CLOSED);

        nothingWasInserted();
        verify(commentDao, never()).countByUserSince(anyLong(), any());
    }

    @Test
    void aSixthPostThatWaitedForTheLockCountsTheFifthAndIsRefused() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(4);
        // The post that held the lock saved its comment before this one was let through.
        doAnswer(invocation -> when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(5))
                .when(userDao).lockById(OWNER.id());

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TOO_FAST);

        nothingWasInserted();
    }

    // ---- the checks without the text ----

    @Test
    void whoMayCommentIsAnsweredWithoutWritingLockingOrCounting() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());

        for (SessionUser actor : List.of(OWNER, TECH, ADMIN)) {
            service.requireMayComment(actor, TICKET_ID, IP);
        }

        verifyNoInteractions(commentDao, userDao, audit, notifications);
    }

    @Test
    void aStrangerIsRefusedAndAuditedByTheCheckAloneExactlyAsByAPost() {
        stored(TicketStatus.IN_PROGRESS, TECH.id());

        assertThatThrownBy(() -> service.requireMayComment(OTHER_USER, TICKET_ID, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(OTHER_USER, "comment");
        verifyNoInteractions(commentDao, notifications);
    }

    @Test
    void aTechnicianWhoMayOnlyViewTheTicketIsRefusedByTheCheckAloneToo() {
        stored(TicketStatus.OPEN, null);

        assertThatThrownBy(() -> service.requireMayComment(TECH, TICKET_ID, IP))
                .isInstanceOf(ForbiddenException.class);

        onlyTheDenialWasAudited(TECH, "comment");
    }

    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"CLOSED", "CANCELLED"})
    void theCheckAloneAnswersClosedForAFinishedTicketAndForbiddenFirstForAStranger(TicketStatus status) {
        stored(status, TECH.id());

        assertThatThrownBy(() -> service.requireMayComment(OWNER, TICKET_ID, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TICKET_CLOSED);
        verifyNoInteractions(audit);
        // A stranger learns nothing about the status.
        assertThatThrownBy(() -> service.requireMayComment(OTHER_USER, TICKET_ID, IP))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void theCheckAloneAnswersNotFoundForATicketThatDoesNotExist() {
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireMayComment(OWNER, 99, IP)).isInstanceOf(NotFoundException.class);

        verifyNoInteractions(audit, commentDao);
    }

    // ---- audit and transaction ----

    @Test
    void noAuditDetailEverHoldsTheCommentText() {
        stored(TicketStatus.OPEN, null);
        when(commentDao.insert(anyLong(), anyLong(), any())).thenReturn(43L);

        service.add(OWNER, TICKET_ID, BODY, IP);

        verify(audit, never()).log(any(), anyString(), any(), any(), org.mockito.ArgumentMatchers.contains("remote"),
                any());
    }

    @Test
    void anAttemptToAddIsOneNewTransactionThatKeepsTheAuditRowOfARefusal() throws Exception {
        Transactional annotation = CommentAttemptImpl.class.getMethod("run", LongSupplier.class)
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        assertThat(annotation.noRollbackFor())
                .containsExactlyInAnyOrder(ForbiddenException.class, CommentRefusedException.class);
        assertThat(annotation.rollbackFor()).isEmpty();
    }

    @Test
    void addItselfOpensNoTransactionSoEachAttemptIsTheOnlyOne() throws Exception {
        // A transaction around the attempts would hold a second connection, and would keep the locks
        // of nothing: the attempts are the transactions.
        assertThat(CommentServiceImpl.class.getAnnotation(Transactional.class)).isNull();
        assertThat(CommentServiceImpl.class
                .getMethod("add", SessionUser.class, long.class, String.class, String.class)
                .getAnnotation(Transactional.class)).isNull();
        assertThat(CommentServiceImpl.class
                .getMethod("requireMayComment", SessionUser.class, long.class, String.class)
                .getAnnotation(Transactional.class)).isNull();
    }
}
