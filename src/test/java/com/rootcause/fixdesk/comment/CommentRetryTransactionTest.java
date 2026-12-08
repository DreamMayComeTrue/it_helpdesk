package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/**
 * The second attempt to add a comment really runs in a new transaction, and a
 * refusal is committed, once. The two real beans are wired with Spring's
 * transaction proxies and a transaction manager that only writes down what it is
 * asked for; the DAOs are mocks, so no database is needed. A call inside one
 * class would not pass a proxy, and then the lists below would hold no "begin"
 * at all.
 */
class CommentRetryTransactionTest {

    private static final String IP = "10.0.0.1";
    private static final long TICKET_ID = 7;
    private static final String BODY = "I tried the other remote and it still shows nothing.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser OWNER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser OTHER_USER = new SessionUser(11, "Daniel", Role.USER);
    private static final long FARID = 20;

    /** In the order they happen: the transactions, and what the mocks are asked to write between them. */
    static class Events {

        private final List<String> list = new ArrayList<>();

        void add(String event) {
            list.add(event);
        }
    }

    /** Writes down every transaction the proxies open and how each one ends. */
    static class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final transient Events events;

        RecordingTransactionManager(Events events) {
            this.events = events;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            events.add("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            events.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            events.add("rollback");
        }
    }

    /**
     * Handed to the context by name in each test. Not a @Configuration on purpose: the
     * wiring test scans this package and must not find these beans.
     */
    @EnableTransactionManagement
    @Import({CommentServiceImpl.class, CommentAttemptImpl.class})
    static class CommentBeans {

        @Bean
        Events events() {
            return new Events();
        }

        @Bean
        RecordingTransactionManager transactionManager(Events events) {
            return new RecordingTransactionManager(events);
        }

        /** Ticket 7 of Aina, in progress with Farid. */
        @Bean
        TicketDao ticketDao() {
            TicketDao dao = mock(TicketDao.class);
            when(dao.findById(TICKET_ID)).thenReturn(Optional.of(new Ticket(TICKET_ID, "Projector will not turn on",
                    "No light.", 2, 4, null, OWNER.id(), FARID, "IN_PROGRESS", "PENDING", null, null, "NONE", false,
                    true, null, null, null, CREATED, CREATED, null, "Projector / AV", "Lecture Room 1", "Block A",
                    "Aina", "Farid")));
            return dao;
        }

        /** Every insert gets the next id, from 31. */
        @Bean
        CommentDao commentDao(Events events) {
            CommentDao dao = mock(CommentDao.class);
            AtomicLong nextId = new AtomicLong(31);
            when(dao.insert(anyLong(), anyLong(), any())).thenAnswer(invocation -> {
                long id = nextId.getAndIncrement();
                events.add("comment " + id);
                return id;
            });
            return dao;
        }

        @Bean
        UserDao userDao(Events events) {
            UserDao dao = mock(UserDao.class);
            doAnswer(invocation -> {
                events.add("lock " + invocation.getArgument(0));
                return null;
            }).when(dao).lockById(anyLong());
            return dao;
        }

        @Bean
        NotificationService notificationService(Events events) {
            NotificationService service = mock(NotificationService.class);
            doAnswer(invocation -> {
                events.add("notify");
                return null;
            }).when(service).notifyComment(any(), any());
            return service;
        }

        @Bean
        AuditService auditService(Events events) {
            AuditService audit = mock(AuditService.class);
            doAnswer(invocation -> {
                events.add("audit " + invocation.getArgument(1) + " " + invocation.getArgument(4));
                return null;
            }).when(audit).log(any(), any(), any(), any(), any(), any());
            return audit;
        }

        @Bean
        OwnershipChecker ownershipChecker() {
            return new OwnershipChecker();
        }

        @Bean
        Clock clock() {
            return Clock.systemDefaultZone();
        }
    }

    private static AnnotationConfigApplicationContext context() {
        return new AnnotationConfigApplicationContext(CommentBeans.class);
    }

    private static List<String> events(AnnotationConfigApplicationContext context) {
        return context.getBean(Events.class).list;
    }

    private static CannotAcquireLockException deadlock() {
        return new CannotAcquireLockException("Deadlock found when trying to get lock");
    }

    // ---- a comment ----

    @Test
    void aCommentWithoutTroubleIsOneTransaction() {
        try (AnnotationConfigApplicationContext context = context()) {
            long id = context.getBean(CommentService.class).add(OWNER, TICKET_ID, BODY, IP);

            assertThat(id).isEqualTo(31L);
            assertThat(events(context)).containsExactly("begin", "lock 10", "comment 31",
                    "audit COMMENT_ADDED comment=31", "notify", "commit");
        }
    }

    @Test
    void afterALostDeadlockOnTheLockTheFirstTransactionIsRolledBackAndTheCommentIsWrittenInASecondOne() {
        try (AnnotationConfigApplicationContext context = context()) {
            Events events = context.getBean(Events.class);
            doAnswer(invocation -> {
                throw deadlock();
            }).doAnswer(invocation -> {
                events.add("lock " + invocation.getArgument(0));
                return null;
            }).when(context.getBean(UserDao.class)).lockById(OWNER.id());

            long id = context.getBean(CommentService.class).add(OWNER, TICKET_ID, BODY, IP);

            assertThat(id).isEqualTo(31L);
            assertThat(events(context)).containsExactly("begin", "rollback", "begin", "lock 10", "comment 31",
                    "audit COMMENT_ADDED comment=31", "notify", "commit");
        }
    }

    @Test
    void aDeadlockOnTheNotificationTakesTheCommentAndItsAuditRowWithItAndTheSecondTransactionWritesThemAgain() {
        try (AnnotationConfigApplicationContext context = context()) {
            Events events = context.getBean(Events.class);
            doAnswer(invocation -> {
                throw deadlock();
            }).doAnswer(invocation -> {
                events.add("notify");
                return null;
            }).when(context.getBean(NotificationService.class)).notifyComment(any(), any());

            long id = context.getBean(CommentService.class).add(OWNER, TICKET_ID, BODY, IP);

            // Comment 31 and its audit row were rolled back: what is committed is comment 32, once.
            assertThat(id).isEqualTo(32L);
            assertThat(events(context)).containsExactly(
                    "begin", "lock 10", "comment 31", "audit COMMENT_ADDED comment=31", "rollback",
                    "begin", "lock 10", "comment 32", "audit COMMENT_ADDED comment=32", "notify", "commit");
        }
    }

    @Test
    void afterTwoLostDeadlocksBothTransactionsAreRolledBackAndTheFailureReachesTheCaller() {
        try (AnnotationConfigApplicationContext context = context()) {
            doAnswer(invocation -> {
                throw deadlock();
            }).when(context.getBean(NotificationService.class)).notifyComment(any(), any());

            assertThatThrownBy(() -> context.getBean(CommentService.class).add(OWNER, TICKET_ID, BODY, IP))
                    .isInstanceOf(CannotAcquireLockException.class);

            // Nothing is committed, and there is no third attempt.
            assertThat(events(context)).containsExactly(
                    "begin", "lock 10", "comment 31", "audit COMMENT_ADDED comment=31", "rollback",
                    "begin", "lock 10", "comment 32", "audit COMMENT_ADDED comment=32", "rollback");
        }
    }

    @Test
    void aFailureThatWillNotPassIsRolledBackOnceAndReachesTheCaller() {
        try (AnnotationConfigApplicationContext context = context()) {
            doAnswer(invocation -> {
                throw new DataIntegrityViolationException("Cannot add or update a child row");
            }).when(context.getBean(CommentDao.class)).insert(anyLong(), anyLong(), any());

            assertThatThrownBy(() -> context.getBean(CommentService.class).add(OWNER, TICKET_ID, BODY, IP))
                    .isInstanceOf(DataIntegrityViolationException.class);

            assertThat(events(context)).containsExactly("begin", "lock 10", "rollback");
        }
    }

    // ---- a refusal is committed, once ----

    @Test
    void theAuditRowOfAStrangersAttemptIsCommittedInOneTransactionAndNeverWrittenTwice() {
        try (AnnotationConfigApplicationContext context = context()) {
            assertThatThrownBy(() -> context.getBean(CommentService.class).add(OTHER_USER, TICKET_ID, BODY, IP))
                    .isInstanceOf(ForbiddenException.class);

            assertThat(events(context)).containsExactly("begin", "lock 11", "audit TICKET_ACCESS_DENIED comment",
                    "commit");
        }
    }

    @Test
    void theAuditRowOfAPostThatCameTooFastIsCommittedInOneTransactionAndNeverWrittenTwice() {
        try (AnnotationConfigApplicationContext context = context()) {
            when(context.getBean(CommentDao.class).countByUserSince(anyLong(), any())).thenReturn(5);

            assertThatThrownBy(() -> context.getBean(CommentService.class).add(OWNER, TICKET_ID, BODY, IP))
                    .isInstanceOf(CommentRefusedException.class)
                    .hasMessage(CommentRefusedException.TOO_FAST);

            assertThat(events(context)).containsExactly("begin", "lock 10", "audit COMMENT_RATE_LIMITED limit=5/min",
                    "commit");
        }
    }

    @Test
    void aStrangerWhoseFirstAttemptLostADeadlockIsAuditedOnceByTheSecond() {
        try (AnnotationConfigApplicationContext context = context()) {
            Events events = context.getBean(Events.class);
            AuditService audit = context.getBean(AuditService.class);
            // The audit insert itself is ended by the database the first time.
            doAnswer(invocation -> {
                events.add("audit lost");
                throw deadlock();
            }).doAnswer(invocation -> {
                events.add("audit " + invocation.getArgument(1) + " " + invocation.getArgument(4));
                return null;
            }).when(audit).log(any(), any(), any(), any(), any(), any());

            assertThatThrownBy(() -> context.getBean(CommentService.class).add(OTHER_USER, TICKET_ID, BODY, IP))
                    .isInstanceOf(ForbiddenException.class);

            // The row that was lost went with its transaction: one row is committed.
            assertThat(events(context)).containsExactly("begin", "lock 11", "audit lost", "rollback",
                    "begin", "lock 11", "audit TICKET_ACCESS_DENIED comment", "commit");
        }
    }

    @Test
    void aClosedTicketATextThatIsTooLongAndAnUnknownTicketAreEachOneTransactionAndNoSecondAttempt() {
        try (AnnotationConfigApplicationContext context = context()) {
            CommentService service = context.getBean(CommentService.class);
            List<String> events = events(context);

            // Nothing was written: the answer of the rules ends the one transaction.
            assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, "x".repeat(2001), IP))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(events).containsExactly("begin", "lock 10", "rollback");
            events.clear();

            assertThatThrownBy(() -> service.add(OWNER, 99, BODY, IP)).isInstanceOf(NotFoundException.class);
            assertThat(events).containsExactly("begin", "lock 10", "rollback");
            events.clear();

            when(context.getBean(TicketDao.class).findById(TICKET_ID)).thenReturn(Optional.of(new Ticket(TICKET_ID,
                    "Projector will not turn on", "No light.", 2, 4, null, OWNER.id(), FARID, "CLOSED", "PENDING",
                    null, null, "NONE", false, true, null, null, null, CREATED, CREATED, null, "Projector / AV",
                    "Lecture Room 1", "Block A", "Aina", "Farid")));
            assertThatThrownBy(() -> service.add(OWNER, TICKET_ID, BODY, IP))
                    .isInstanceOf(CommentRefusedException.class)
                    .hasMessage(CommentRefusedException.TICKET_CLOSED);
            assertThat(events).containsExactly("begin", "lock 10", "commit");
        }
    }

    // ---- what opens no transaction ----

    @Test
    void theCheckWithoutTheTextAndTheThreadOpenNoTransaction() {
        try (AnnotationConfigApplicationContext context = context()) {
            CommentService service = context.getBean(CommentService.class);

            service.requireMayComment(OWNER, TICKET_ID, IP);
            service.panel(OWNER, TICKET_ID, IP);
            assertThatThrownBy(() -> service.requireMayComment(OTHER_USER, TICKET_ID, IP))
                    .isInstanceOf(ForbiddenException.class);

            // The audit row of the refusal is kept as it is written.
            assertThat(events(context)).containsExactly("audit TICKET_ACCESS_DENIED comment");
        }
    }

    @Test
    void theAttemptsAreReachedThroughATransactionalProxy() {
        try (AnnotationConfigApplicationContext context = context()) {
            assertThat(AopUtils.isAopProxy(context.getBean(CommentAttempt.class))).isTrue();
        }
    }
}
