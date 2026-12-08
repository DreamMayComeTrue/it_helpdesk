package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/**
 * The second attempt to start an alert really runs in a new transaction. The two
 * real beans are wired with Spring's transaction proxies and a transaction manager
 * that only writes down what it is asked for; the DAOs are mocks, so no database
 * is needed. A call inside one class would not pass a proxy, and then the list
 * below would hold a single "begin".
 */
class EscalationRetryTransactionTest {

    private static final long TICKET_ID = 7;
    private static final long FARID = 2;

    /** In the order they happen: the transactions, and the writes of the mocked DAOs between them. */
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
    @Import({EscalationServiceImpl.class, EscalationStarterImpl.class})
    static class EscalationBeans {

        @Bean
        Events events() {
            return new Events();
        }

        @Bean
        RecordingTransactionManager transactionManager(Events events) {
            return new RecordingTransactionManager(events);
        }

        @Bean
        EscalationDao escalationDao(Events events) {
            EscalationDao dao = mock(EscalationDao.class);
            when(dao.firstOnDuty("TECHNICIAN")).thenReturn(Optional.of(FARID));
            when(dao.insertStep(anyLong(), any(), anyInt(), any(), any(), any())).thenAnswer(invocation -> {
                events.add("row");
                return 1L;
            });
            return dao;
        }

        @Bean
        NotificationDao notificationDao() {
            return mock(NotificationDao.class);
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
        Clock clock() {
            return Clock.systemDefaultZone();
        }
    }

    private static TicketUrgencyState urgent() {
        return new TicketUrgencyState(TICKET_ID, "OPEN", "LIFE_SAFETY");
    }

    private static List<String> events(AnnotationConfigApplicationContext context) {
        return context.getBean(Events.class).list;
    }

    @Test
    void aStartWithoutTroubleIsOneTransaction() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                EscalationBeans.class)) {
            when(context.getBean(EscalationDao.class).lockTicket(TICKET_ID)).thenReturn(Optional.of(urgent()));

            context.getBean(EscalationService.class).start(TICKET_ID, "LIFE_SAFETY", true);

            assertThat(events(context)).containsExactly("begin", "row",
                    "audit ESCALATION_STARTED level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=1",
                    "commit");
        }
    }

    @Test
    void afterALostDeadlockTheFirstTransactionIsRolledBackAndTheRowsAreWrittenInASecondOne() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                EscalationBeans.class)) {
            when(context.getBean(EscalationDao.class).lockTicket(TICKET_ID))
                    .thenThrow(new CannotAcquireLockException("Deadlock found when trying to get lock"))
                    .thenReturn(Optional.of(urgent()));

            assertThatCode(() -> context.getBean(EscalationService.class).start(TICKET_ID, "LIFE_SAFETY", true))
                    .doesNotThrowAnyException();

            assertThat(events(context)).containsExactly("begin", "rollback", "begin", "row",
                    "audit ESCALATION_STARTED level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=1",
                    "commit");
        }
    }

    @Test
    void aDeadlockAfterTheFirstRowTakesThatRowWithItAndTheSecondTransactionWritesItAgain() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                EscalationBeans.class)) {
            when(context.getBean(EscalationDao.class).lockTicket(TICKET_ID)).thenReturn(Optional.of(urgent()));
            NotificationDao notifications = context.getBean(NotificationDao.class);
            doAnswer(invocation -> {
                throw new CannotAcquireLockException("Deadlock found when trying to get lock");
            }).doNothing().when(notifications).insert(eq(FARID), any(), any());

            context.getBean(EscalationService.class).start(TICKET_ID, "LIFE_SAFETY", true);

            assertThat(events(context)).containsExactly("begin", "row", "rollback", "begin", "row",
                    "audit ESCALATION_STARTED level=LIFE_SAFETY verified=true step=1 channel=IN_APP contacts=1",
                    "commit");
        }
    }

    @Test
    void afterTwoLostDeadlocksBothAreRolledBackAndTheFailureIsAuditedInAThirdTransactionThatCommits() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                EscalationBeans.class)) {
            when(context.getBean(EscalationDao.class).lockTicket(TICKET_ID))
                    .thenThrow(new CannotAcquireLockException("Deadlock found when trying to get lock"));

            assertThatCode(() -> context.getBean(EscalationService.class).start(TICKET_ID, "LIFE_SAFETY", true))
                    .doesNotThrowAnyException();

            assertThat(events(context)).containsExactly("begin", "rollback", "begin", "rollback", "begin",
                    "audit ESCALATION_FAILED level=LIFE_SAFETY error=CannotAcquireLockException", "commit");
        }
    }

    @Test
    void aFailureThatWillNotPassIsRolledBackOnceAndAuditedInItsOwnTransaction() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                EscalationBeans.class)) {
            when(context.getBean(EscalationDao.class).lockTicket(TICKET_ID))
                    .thenThrow(new IllegalStateException("database is away"));

            assertThatCode(() -> context.getBean(EscalationService.class).start(TICKET_ID, "LIFE_SAFETY", true))
                    .doesNotThrowAnyException();

            assertThat(events(context)).containsExactly("begin", "rollback", "begin",
                    "audit ESCALATION_FAILED level=LIFE_SAFETY error=IllegalStateException", "commit");
        }
    }

    @Test
    void theStarterIsReachedThroughItsTransactionalProxy() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                EscalationBeans.class)) {
            assertThat(AopUtils.isAopProxy(context.getBean(EscalationStarter.class))).isTrue();
        }
    }
}
