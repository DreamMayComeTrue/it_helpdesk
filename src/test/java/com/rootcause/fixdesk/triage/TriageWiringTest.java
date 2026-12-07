package com.rootcause.fixdesk.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.time.Clock;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.ticket.LocationDao;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketPagePanel;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;
import com.rootcause.fixdesk.workflow.IncidentProperties;
import com.rootcause.fixdesk.workflow.StatusService;
import com.rootcause.fixdesk.workflow.WorkflowTicketPanel;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * The beans of the triage package start together with those of the workflow package,
 * without a database: every class has its stereotype, nothing depends on itself in a
 * circle, and no two beans answer to the same single-bean interface. Scheduling and
 * async execution are not switched on here, so the sweep never runs.
 */
class TriageWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = {QueueService.class, StatusService.class})
    @EnableConfigurationProperties({TriageProperties.class, IncidentProperties.class})
    @EnableTransactionManagement
    static class ModuleBeans {

        static final JdbcTemplate JDBC = mock(JdbcTemplate.class);

        @Bean
        JdbcTemplate jdbcTemplate() {
            return JDBC;
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        TicketDao ticketDao() {
            return mock(TicketDao.class);
        }

        @Bean
        LocationDao locationDao() {
            return mock(LocationDao.class);
        }

        @Bean
        DutyService dutyService() {
            return mock(DutyService.class);
        }

        @Bean
        UserDao userDao() {
            return mock(UserDao.class);
        }

        @Bean
        AuditService auditService() {
            return mock(AuditService.class);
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

    @Test
    void theTriageBeansStartTogetherWithTheWorkflowBeans() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ModuleBeans.class)) {
            assertThat(context.getBean(TriageService.class)).isInstanceOf(TriageServiceImpl.class);
            assertThat(context.getBean(QueueService.class)).isNotNull();
            assertThat(context.getBean(AiActionService.class)).isInstanceOf(AiActionServiceImpl.class);
            assertThat(context.getBean(AssessmentStore.class)).isNotNull();
            assertThat(context.getBean(TriageDao.class)).isInstanceOf(JdbcTriageDao.class);
            assertThat(context.getBean(AiDecisionDao.class)).isInstanceOf(JdbcAiDecisionDao.class);
            assertThat(context.getBean(AiActionDao.class)).isInstanceOf(JdbcAiActionDao.class);
            assertThat(context.getBean(QueueController.class)).isNotNull();
            assertThat(context.getBean(OverrideController.class)).isNotNull();
            assertThat(context.getBean(AssignmentController.class)).isNotNull();
            assertThat(context.getBean(AiActionController.class)).isNotNull();
            assertThat(context.getBean(TriageEventListener.class)).isNotNull();
            assertThat(context.getBean(TriageSweepJob.class)).isNotNull();
            assertThat(context.getBean(RuleScorer.class)).isNotNull();
            assertThat(context.getBean(UrgencyEvaluator.class)).isNotNull();
            assertThat(context.getBean(QueueRanker.class)).isNotNull();
        }
    }

    @Test
    void theOnlyAssessorIsTheRulesOnlyOne() {
        // No model is called: the assessment runs on the rules alone.
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ModuleBeans.class)) {
            assertThat(context.getBeansOfType(AiAssessor.class).values()).singleElement()
                    .isInstanceOf(RulesOnlyAiAssessor.class);
        }
    }

    @Test
    void theTicketPageGetsBothPanels() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ModuleBeans.class)) {
            assertThat(context.getBeansOfType(TicketPagePanel.class).values()).hasSize(2)
                    .hasAtLeastOneElementOfType(TriageTicketPanel.class)
                    .hasAtLeastOneElementOfType(WorkflowTicketPanel.class);
        }
    }

    @Test
    void theServicesWithATransactionAreProxiesSoTheirAnnotationsTakeEffect() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ModuleBeans.class)) {
            assertThat(AopUtils.isAopProxy(context.getBean(QueueService.class))).isTrue();
            assertThat(AopUtils.isAopProxy(context.getBean(AssessmentStore.class))).isTrue();
            // The assessment itself holds no transaction: only the store does.
            assertThat(AopUtils.isAopProxy(context.getBean(TriageService.class))).isFalse();
        }
    }

    @Test
    void withoutAnySettingTheDefaultsApply() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ModuleBeans.class)) {
            assertThat(context.getBean(TriageProperties.class)).isEqualTo(TriageFixtures.defaults());
        }
    }

    @Test
    void startingTheBeansRunsNoStatement() {
        // Without scheduling switched on the sweep job is only a bean: nothing touches the database at start.
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                ModuleBeans.class)) {
            assertThat(context.getBean(TriageSweepJob.class)).isNotNull();
            // Spring calls the template's own start-up hook; no query and no update may follow it.
            assertThat(mockingDetails(ModuleBeans.JDBC).getInvocations())
                    .allMatch(call -> call.getMethod().getName().equals("afterPropertiesSet"));
        }
    }
}
