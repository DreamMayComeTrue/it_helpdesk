package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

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
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;

/**
 * Two people commenting on one ticket at the same moment can wait for each other,
 * and the database ends one of the two. That attempt is made once more; a second
 * failure reaches the caller; an answer of the rules is never tried again. Mocked
 * DAOs: what a rolled-back attempt leaves behind is shown by
 * CommentRetryTransactionTest.
 */
class CommentRetryTest {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final String BODY = "I tried the other remote and it still shows nothing.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser OTHER_USER = new SessionUser(11, "Daniel", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CommentDao commentDao = mock(CommentDao.class);
    private final UserDao userDao = mock(UserDao.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final AuditService audit = mock(AuditService.class);
    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
    /** Each attempt runs as a plain call here. */
    private final CommentServiceImpl service = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
            new OwnershipChecker(), audit, clock);

    private Ticket stored(TicketStatus status) {
        Ticket ticket = new Ticket(TICKET_ID, "Projector will not turn on", "No light.", 2, 4, null, OWNER.id(),
                TECH.id(), status.name(), "PENDING", null, null, "NONE", false, true, null, null, null, CREATED,
                CREATED, null, "Projector / AV", "Lecture Room 1", "Block A", "Aina", "Farid");
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
        return ticket;
    }

    private static CannotAcquireLockException deadlock() {
        return new CannotAcquireLockException("Deadlock found when trying to get lock",
                new SQLException("Deadlock found when trying to get lock; try restarting transaction", "40001", 1213));
    }

    // ---- a failure that passes ----

    @Test
    @SuppressWarnings("deprecation")
    void afterOneLostDeadlockTheCommentAndItsNotificationsAreWrittenOnceByTheSecondAttempt() {
        Ticket ticket = stored(TicketStatus.IN_PROGRESS);
        // The older name of the same failure; Spring still has it.
        doThrow(new DeadlockLoserDataAccessException("Deadlock found when trying to get lock", null))
                .doNothing().when(userDao).lockById(OWNER.id());
        when(commentDao.insert(TICKET_ID, OWNER.id(), BODY)).thenReturn(31L);

        long id = service.add(OWNER, TICKET_ID, BODY, IP);

        assertThat(id).isEqualTo(31L);
        verify(userDao, times(2)).lockById(OWNER.id());
        verify(commentDao, times(1)).insert(TICKET_ID, OWNER.id(), BODY);
        verify(audit, times(1)).log(OWNER.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=31", IP);
        verify(notifications, times(1)).notifyComment(ticket, OWNER);
        verifyNoMoreInteractions(audit, notifications);
    }

    @Test
    void aDeadlockOnTheNotificationOfTheOtherPersonIsTriedAgainFromTheLockAndTheSecondIdIsReturned() {
        // Where it happens: the insert of the notification needs the row of the other person.
        Ticket ticket = stored(TicketStatus.IN_PROGRESS);
        when(commentDao.insert(TICKET_ID, OWNER.id(), BODY)).thenReturn(31L, 32L);
        doThrow(deadlock()).doNothing().when(notifications).notifyComment(ticket, OWNER);

        long id = service.add(OWNER, TICKET_ID, BODY, IP);

        // The comment of the first attempt went with its transaction; the one that stays is the second.
        assertThat(id).isEqualTo(32L);
        verify(userDao, times(2)).lockById(OWNER.id());
        verify(ticketDao, times(2)).findById(TICKET_ID);
        verify(commentDao, times(2)).countByUserSince(OWNER.id(), NOW.minusMinutes(1));
        verify(notifications, times(2)).notifyComment(ticket, OWNER);
        verify(audit).log(OWNER.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=32", IP);
    }

    static Stream<TransientDataAccessException> failuresThatMayPass() {
        return Stream.of(
                new CannotAcquireLockException("Deadlock found when trying to get lock"),
                new PessimisticLockingFailureException("Lock wait timeout exceeded"),
                new CannotSerializeTransactionException("could not serialize"),
                new QueryTimeoutException("Statement cancelled"));
    }

    @ParameterizedTest
    @MethodSource("failuresThatMayPass")
    void everyFailureThatMayPassIsTriedOnceMore(TransientDataAccessException failure) {
        stored(TicketStatus.OPEN);
        doThrow(failure).doNothing().when(userDao).lockById(OWNER.id());
        when(commentDao.insert(TICKET_ID, OWNER.id(), BODY)).thenReturn(33L);

        assertThat(service.add(OWNER, TICKET_ID, BODY, IP)).isEqualTo(33L);

        verify(userDao, times(2)).lockById(OWNER.id());
        verify(commentDao).insert(TICKET_ID, OWNER.id(), BODY);
    }

    @Test
    @SuppressWarnings("deprecation")
    void theLockFailuresOfSpringAreAllFailuresThatMayPass() {
        // One catch covers them. Should a later Spring move one of them, this says so.
        assertThat(TransientDataAccessException.class).isAssignableFrom(PessimisticLockingFailureException.class);
        assertThat(TransientDataAccessException.class).isAssignableFrom(CannotAcquireLockException.class);
        assertThat(TransientDataAccessException.class).isAssignableFrom(DeadlockLoserDataAccessException.class);
        assertThat(TransientDataAccessException.class).isAssignableFrom(CannotSerializeTransactionException.class);
    }

    // ---- a failure that stays ----

    @Test
    void afterTwoLostDeadlocksTheFailureReachesTheCallerAndNothingIsWritten() {
        stored(TicketStatus.IN_PROGRESS);
        CannotAcquireLockException second = deadlock();
        doThrow(deadlock()).doThrow(second).doNothing().when(userDao).lockById(OWNER.id());

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP)).isSameAs(second);

        // Two attempts and no third.
        verify(userDao, times(2)).lockById(OWNER.id());
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(audit, notifications);
    }

    @Test
    void twoDeadlocksOnTheNotificationReachTheCallerAfterTwoAttempts() {
        Ticket ticket = stored(TicketStatus.IN_PROGRESS);
        when(commentDao.insert(TICKET_ID, OWNER.id(), BODY)).thenReturn(31L, 32L, 33L);
        doThrow(deadlock()).when(notifications).notifyComment(ticket, OWNER);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CannotAcquireLockException.class);

        verify(notifications, times(2)).notifyComment(ticket, OWNER);
        verify(commentDao, times(2)).insert(TICKET_ID, OWNER.id(), BODY);
    }

    @Test
    void aLostDeadlockFollowedByAnotherKindOfFailureEndsWithThatFailure() {
        stored(TicketStatus.OPEN);
        doThrow(deadlock()).doThrow(new IllegalStateException("boom")).when(userDao).lockById(OWNER.id());

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP)).isInstanceOf(IllegalStateException.class);

        verify(userDao, times(2)).lockById(OWNER.id());
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
    }

    static Stream<RuntimeException> failuresThatWillNotPass() {
        return Stream.of(
                new DataIntegrityViolationException("Cannot add or update a child row"),
                new DataAccessResourceFailureException("Connection refused"),
                new RecoverableDataAccessException("Connection reset"),
                new IllegalStateException("boom"));
    }

    @ParameterizedTest
    @MethodSource("failuresThatWillNotPass")
    void aFailureThatWillNotPassIsNotTriedAgain(RuntimeException failure) {
        stored(TicketStatus.OPEN);
        doThrow(failure).when(commentDao).insert(TICKET_ID, OWNER.id(), BODY);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP)).isSameAs(failure);

        verify(userDao, times(1)).lockById(OWNER.id());
        verify(commentDao, times(1)).insert(TICKET_ID, OWNER.id(), BODY);
        verifyNoInteractions(audit, notifications);
    }

    // ---- an answer of the rules is given once ----

    @Test
    void aStrangerIsRefusedAndAuditedOnceAndNeverTriedAgain() {
        stored(TicketStatus.IN_PROGRESS);

        assertThatThrownBy(() -> service.add(OTHER_USER, TICKET_ID, BODY, IP))
                .isInstanceOf(ForbiddenException.class);

        verify(userDao, times(1)).lockById(OTHER_USER.id());
        verify(ticketDao, times(1)).findById(TICKET_ID);
        verify(audit, times(1)).log(OTHER_USER.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comment", IP);
        verifyNoMoreInteractions(audit);
        verifyNoInteractions(commentDao, notifications);
    }

    @Test
    void thePersonWhoPostsTooFastIsRefusedAndAuditedOnceAndNeverTriedAgain() {
        stored(TicketStatus.IN_PROGRESS);
        when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(5);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TOO_FAST);

        verify(userDao, times(1)).lockById(OWNER.id());
        verify(commentDao, times(1)).countByUserSince(OWNER.id(), NOW.minusMinutes(1));
        verify(audit, times(1)).log(OWNER.id(), "COMMENT_RATE_LIMITED", "TICKET", TICKET_ID, "limit=5/min", IP);
        verifyNoMoreInteractions(audit);
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(notifications);
    }

    @Test
    void aClosedTicketIsRefusedOnceAndNeverTriedAgain() {
        stored(TicketStatus.CLOSED);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TICKET_CLOSED);

        verify(userDao, times(1)).lockById(OWNER.id());
        verify(ticketDao, times(1)).findById(TICKET_ID);
        verifyNoInteractions(commentDao, audit, notifications);
    }

    @Test
    void aTextTheServiceRefusesIsRefusedOnceAndNeverTriedAgain() {
        stored(TicketStatus.OPEN);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, "x".repeat(2001), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, "   ", IP))
                .isInstanceOf(IllegalArgumentException.class);

        // One lock and one read of the ticket for each of the two posts.
        verify(userDao, times(2)).lockById(OWNER.id());
        verify(ticketDao, times(2)).findById(TICKET_ID);
        verifyNoInteractions(commentDao, audit, notifications);
    }

    @Test
    void aTicketThatDoesNotExistIsNotFoundOnceAndNeverTriedAgain() {
        when(ticketDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.add(OWNER, 99, BODY, IP)).isInstanceOf(NotFoundException.class);

        verify(userDao, times(1)).lockById(OWNER.id());
        verify(ticketDao, times(1)).findById(99);
    }

    @Test
    void aRefusalOnTheSecondAttemptIsTheAnswerAndIsAuditedOnce() {
        // The post that won the deadlock was the fifth of this person within the minute.
        stored(TicketStatus.OPEN);
        doThrow(deadlock()).doNothing().when(userDao).lockById(OWNER.id());
        when(commentDao.countByUserSince(OWNER.id(), NOW.minusMinutes(1))).thenReturn(5);

        assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CommentRefusedException.class)
                .hasMessage(CommentRefusedException.TOO_FAST);

        verify(userDao, times(2)).lockById(OWNER.id());
        verify(audit, times(1)).log(OWNER.id(), "COMMENT_RATE_LIMITED", "TICKET", TICKET_ID, "limit=5/min", IP);
        verifyNoMoreInteractions(audit);
    }

    // ---- the attempts go through the other bean ----

    @Test
    void everythingAnAttemptDoesIsDoneInsideTheTransactionOfTheOtherBean() {
        CommentAttempt attempt = mock(CommentAttempt.class);
        when(attempt.run(any())).thenReturn(31L);
        CommentServiceImpl wired = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
                new OwnershipChecker(), audit, clock, attempt);

        assertThat(wired.add(OWNER, TICKET_ID, BODY, IP)).isEqualTo(31L);

        // The bean was handed the work and did not run it: nothing was locked, read or written outside it.
        verify(attempt, times(1)).run(any(LongSupplier.class));
        verifyNoInteractions(userDao, ticketDao, commentDao, audit, notifications);
    }

    @Test
    void anAttemptTheOtherBeanReportsAsLostIsHandedToItOnceMoreAndNoMore() {
        CommentAttempt attempt = mock(CommentAttempt.class);
        when(attempt.run(any())).thenThrow(deadlock()).thenReturn(34L);
        CommentServiceImpl wired = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
                new OwnershipChecker(), audit, clock, attempt);

        assertThat(wired.add(OWNER, TICKET_ID, BODY, IP)).isEqualTo(34L);
        verify(attempt, times(2)).run(any(LongSupplier.class));

        CommentAttempt alwaysLost = mock(CommentAttempt.class);
        when(alwaysLost.run(any())).thenThrow(deadlock());
        CommentServiceImpl unlucky = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
                new OwnershipChecker(), audit, clock, alwaysLost);

        assertThatThrownBy(() -> unlucky.add(OWNER, TICKET_ID, BODY, IP))
                .isInstanceOf(CannotAcquireLockException.class);
        verify(alwaysLost, times(CommentServiceImpl.MAX_ATTEMPTS)).run(any(LongSupplier.class));
        assertThat(CommentServiceImpl.MAX_ATTEMPTS).isEqualTo(2);
    }

    @Test
    void whatTheOtherBeanThrowsForARefusalLeavesAddAsItIsAfterOneAttempt() {
        for (RuntimeException answer : new RuntimeException[] {
                new ForbiddenException("No access to this ticket"),
                new CommentRefusedException(CommentRefusedException.TOO_FAST),
                new CommentRefusedException(CommentRefusedException.TICKET_CLOSED),
                new IllegalArgumentException("The comment is missing or too long"),
                new NotFoundException("Ticket not found")}) {
            CommentAttempt attempt = mock(CommentAttempt.class);
            when(attempt.run(any())).thenThrow(answer);
            CommentServiceImpl wired = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
                    new OwnershipChecker(), audit, clock, attempt);

            assertThatThrownBy(() -> wired.add(OWNER, TICKET_ID, BODY, IP)).isSameAs(answer);
            verify(attempt, times(1)).run(any(LongSupplier.class));
        }
    }

    @Test
    void theCheckWithoutTheTextNeverGoesThroughTheOtherBean() {
        stored(TicketStatus.IN_PROGRESS);
        CommentAttempt attempt = mock(CommentAttempt.class);
        CommentServiceImpl wired = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
                new OwnershipChecker(), audit, clock, attempt);

        wired.requireMayComment(OWNER, TICKET_ID, IP);
        wired.panel(OWNER, TICKET_ID, IP);

        verifyNoInteractions(attempt, userDao);
    }

    @Test
    void theAttemptBeanReturnsWhatTheWorkReturnsAndLetsItsExceptionThrough() {
        CommentAttemptImpl attempt = new CommentAttemptImpl();
        IllegalStateException failure = new IllegalStateException("boom");

        assertThat(attempt.run(() -> 41L)).isEqualTo(41L);
        assertThatThrownBy(() -> attempt.run(() -> {
            throw failure;
        })).isSameAs(failure);
    }

    @Test
    void aCommentWithoutTroubleIsOneAttempt() {
        Ticket ticket = stored(TicketStatus.OPEN);
        when(commentDao.insert(TICKET_ID, OWNER.id(), BODY)).thenReturn(35L);

        assertThat(service.add(OWNER, TICKET_ID, BODY, IP)).isEqualTo(35L);

        verify(userDao, times(1)).lockById(OWNER.id());
        verify(commentDao, times(1)).insert(TICKET_ID, OWNER.id(), BODY);
        verify(notifications, times(1)).notifyComment(ticket, OWNER);
    }
}
