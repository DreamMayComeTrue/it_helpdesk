package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.ticket.LocationDao;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketPagePanel;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;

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
 * The beans of the workflow package start together without a database: every class
 * has its stereotype, nothing depends on itself in a circle, and the services are
 * reached through their transactional proxies.
 */
class WorkflowWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = StatusService.class)
    @EnableConfigurationProperties(IncidentProperties.class)
    @EnableTransactionManagement
    static class WorkflowBeans {

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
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
    }

    @Test
    void theWorkflowBeansStartTogether() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                WorkflowBeans.class)) {
            assertThat(context.getBean(StatusService.class)).isNotNull();
            assertThat(context.getBean(IncidentService.class)).isNotNull();
            assertThat(context.getBean(StatusDao.class)).isInstanceOf(JdbcStatusDao.class);
            assertThat(context.getBean(StatusHistoryDao.class)).isInstanceOf(JdbcStatusHistoryDao.class);
            assertThat(context.getBean(IncidentDao.class)).isInstanceOf(JdbcIncidentDao.class);
            assertThat(context.getBean(StatusController.class)).isNotNull();
            assertThat(context.getBean(IncidentController.class)).isNotNull();
            assertThat(context.getBean(WorkflowEventListener.class)).isNotNull();
            // The ticket page finds the panel by its interface.
            assertThat(context.getBeansOfType(TicketPagePanel.class).values()).singleElement()
                    .isInstanceOf(WorkflowTicketPanel.class);
        }
    }

    @Test
    void theServicesAreTransactionalProxiesSoTheirAnnotationsTakeEffect() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                WorkflowBeans.class)) {
            assertThat(AopUtils.isAopProxy(context.getBean(StatusService.class))).isTrue();
            assertThat(AopUtils.isAopProxy(context.getBean(IncidentService.class))).isTrue();
        }
    }

    @Test
    void withoutAnySettingTheSuggestionDefaultsApply() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                WorkflowBeans.class)) {
            assertThat(context.getBean(IncidentProperties.class).suggest())
                    .isEqualTo(new IncidentProperties.Suggest(120, 2));
        }
    }
}
