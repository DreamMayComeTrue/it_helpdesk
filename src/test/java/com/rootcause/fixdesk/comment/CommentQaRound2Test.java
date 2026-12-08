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
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;

/**
 * Second review round on Module 5: the comment length after Unicode trimming in the
 * service, the "more are waiting" count at its boundaries, and the retry of a start.
 */
class CommentQaRound2Test {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);
    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);

    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());

    // ---- comments ----

    private final TicketDao ticketDao = mock(TicketDao.class);
    private final CommentDao commentDao = mock(CommentDao.class);
    private final UserDao userDao = mock(UserDao.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final AuditService audit = mock(AuditService.class);
    private final CommentServiceImpl comments = new CommentServiceImpl(ticketDao, commentDao, userDao, notifications,
            new OwnershipChecker(), audit, clock);

    private void anOpenTicketOfTheOwner() {
        Ticket ticket = new Ticket(TICKET_ID, "Projector will not turn on", "No light.", 2, 4, null, OWNER.id(), null,
                "OPEN", "PENDING", null, null, "NONE", false, true, null, null, null, CREATED, CREATED, null,
                "Projector / AV", "Lecture Room 1", "Block A", "Aina", null);
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(ticket));
    }

    @ParameterizedTest
    @ValueSource(strings = {" x ", "　x", "x​", "﻿⁠x᠎"})
    void oneVisibleCharacterBetweenUnicodeSpacesIsTheShortestCommentAndIsStoredAlone(String body) {
        anOpenTicketOfTheOwner();

        comments.add(OWNER, TICKET_ID, body, IP);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), "x");
    }

    @Test
    void twoThousandCharactersBetweenUnicodeSpacesAreSavedWithoutThem() {
        anOpenTicketOfTheOwner();
        String full = "a".repeat(CommentForm.BODY_MAX);

        comments.add(OWNER, TICKET_ID, " 　" + full + "​﻿", IP);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), full);
    }

    @Test
    void twoThousandAndOneVisibleCharactersAreRefusedWhateverSpacesSurroundThem() {
        anOpenTicketOfTheOwner();

        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID,
                " " + "a".repeat(CommentForm.BODY_MAX + 1) + "　", IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(notifications);
    }

    @Test
    void textWithUnicodeSpacesInsideIsStoredExactlyAsTyped() {
        anOpenTicketOfTheOwner();
        String body = "Wi Fi　down​now\nsecond line";

        comments.add(OWNER, TICKET_ID, body, IP);

        verify(commentDao).insert(TICKET_ID, OWNER.id(), body);
    }

    @Test
    void aCommentOfOnlyDirectionMarksIsRefused() {
        anOpenTicketOfTheOwner();

        assertThatThrownBy(() -> comments.add(OWNER, TICKET_ID, "‎‏‎", IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
    }

    // ---- the alerts page: how many more wait ----

    private final EscalationDao escalationDao = mock(EscalationDao.class);
    private final EscalationStarter starter = mock(EscalationStarter.class);
    private final EscalationServiceImpl escalations = new EscalationServiceImpl(escalationDao, starter, audit, clock);

    private static List<AlertRow> rows(int n) {
        return java.util.stream.LongStream.rangeClosed(1, n)
                .mapToObj(i -> new AlertRow(i, i, "LIFE_SAFETY", 1, "IN_APP", CREATED.plusSeconds(i), "Farid", null,
                        null, "OPEN", "Block A", "Lift"))
                .toList();
    }

    @ParameterizedTest(name = "listed {0}, counted {1} -> {2} more")
    @CsvSource({
            "0, 0, 0",
            "1, 1, 0",
            "199, 199, 0",
            "200, 200, 0",
            "200, 201, 1",
            "200, 5000, 4800",
            // A row acknowledged between the two reads: the count is lower than the list.
            "200, 150, 0",
            "200, 0, 0"})
    void theNumberLeftOutIsNeverNegativeAndOnlyAFullListAsksForIt(int listed, long counted, long more) {
        when(escalationDao.waiting(200)).thenReturn(rows(listed));
        when(escalationDao.countWaiting()).thenReturn(counted);
        when(escalationDao.recent(100)).thenReturn(List.of());

        AlertsView view = escalations.alerts(TECH, IP);

        assertThat(view.moreWaiting()).isEqualTo(more);
        assertThat(view.waiting()).hasSize(listed);
        verify(escalationDao, times(listed >= 200 ? 1 : 0)).countWaiting();
    }

    // ---- the start: a retry that fails for another reason ----

    @Test
    void aLostLockFollowedByAFailureThatWillNotPassIsRecordedWithTheSecondFailureAfterTwoAttempts() {
        org.mockito.Mockito.doThrow(new CannotAcquireLockException("lock wait"))
                .doThrow(new IllegalStateException("boom"))
                .when(starter).startFirstStep(TICKET_ID, "LIFE_SAFETY", true);

        escalations.start(TICKET_ID, "LIFE_SAFETY", true);

        verify(starter, times(2)).startFirstStep(TICKET_ID, "LIFE_SAFETY", true);
        verify(starter).recordFailure(eq(TICKET_ID), eq("LIFE_SAFETY"), any(IllegalStateException.class));
    }

    @Test
    void aLostLockThenASuccessRecordsNoFailureAndNoAuditInTheService() {
        org.mockito.Mockito.doThrow(new CannotAcquireLockException("lock wait")).doNothing()
                .when(starter).startFirstStep(TICKET_ID, "ACCESS_CRITICAL", false);

        escalations.start(TICKET_ID, "ACCESS_CRITICAL", false);

        verify(starter, times(2)).startFirstStep(TICKET_ID, "ACCESS_CRITICAL", false);
        verify(starter, never()).recordFailure(anyLong(), anyString(), any());
        verifyNoInteractions(audit);
    }
}
