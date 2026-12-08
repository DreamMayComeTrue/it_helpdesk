package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketPagePanel;
import com.rootcause.fixdesk.user.UserDao;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * The beans of the comment package start together without a database: every class
 * has its stereotype, nothing depends on itself in a circle, and the services are
 * reached through their transactional proxies.
 */
class CommentWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = CommentService.class)
    @EnableTransactionManagement
    static class CommentBeans {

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

        /** Module 1's DAO: a comment locks the row of its author. */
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
    void theCommentBeansStartTogether() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                CommentBeans.class)) {
            assertThat(context.getBean(CommentService.class)).isNotNull();
            assertThat(context.getBean(CommentAttempt.class)).isNotNull();
            assertThat(context.getBean(NotificationService.class)).isNotNull();
            assertThat(context.getBean(EscalationService.class)).isNotNull();
            assertThat(context.getBean(EscalationStarter.class)).isNotNull();
            assertThat(context.getBean(CommentDao.class)).isInstanceOf(JdbcCommentDao.class);
            assertThat(context.getBean(NotificationDao.class)).isInstanceOf(JdbcNotificationDao.class);
            assertThat(context.getBean(EscalationDao.class)).isInstanceOf(JdbcEscalationDao.class);
            assertThat(context.getBean(CommentController.class)).isNotNull();
            assertThat(context.getBean(NotificationController.class)).isNotNull();
            assertThat(context.getBean(AlertController.class)).isNotNull();
            assertThat(context.getBean(NotificationEventListener.class)).isNotNull();
            assertThat(context.getBean(CommentWebConfig.class)).isNotNull();
            // The ticket page finds the panel by its interface.
            assertThat(context.getBeansOfType(TicketPagePanel.class).values()).singleElement()
                    .isInstanceOf(CommentTicketPanel.class);
        }
    }

    @Test
    void theInterceptorIsBuiltByTheConfigurerAndIsNoBean() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                CommentBeans.class)) {
            assertThat(context.getBeansOfType(LayoutBadgeInterceptor.class)).isEmpty();
        }
    }

    @Test
    void theServicesAreTransactionalProxiesSoTheirAnnotationsTakeEffect() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                CommentBeans.class)) {
            // Adding a comment opens no transaction in CommentService itself: each attempt is a
            // transaction of this bean, so it is the one that must be a proxy.
            assertThat(AopUtils.isAopProxy(context.getBean(CommentAttempt.class))).isTrue();
            assertThat(AopUtils.isAopProxy(context.getBean(NotificationService.class))).isTrue();
            assertThat(AopUtils.isAopProxy(context.getBean(EscalationService.class))).isTrue();
            // Each attempt to start an alert is a transaction of this bean: it must be a proxy too.
            assertThat(AopUtils.isAopProxy(context.getBean(EscalationStarter.class))).isTrue();
        }
    }

    @Test
    void theRulesAndTheSentencesAreNotBeansAndCannotBeReplaced() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
                CommentBeans.class)) {
            assertThat(context.getBeansOfType(NotificationRules.class)).isEmpty();
            assertThat(context.getBeansOfType(NotificationMessages.class)).isEmpty();
        }
    }
}
