package com.rootcause.fixdesk.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.ticket.CategoryDao;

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
 * The beans of the kb package start together without a database: every class has
 * its stereotype, and the service is reached through its transactional proxy.
 */
class KbWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = KbService.class)
    @EnableTransactionManagement
    static class KbBeans {

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        CategoryDao categoryDao() {
            return mock(CategoryDao.class);
        }

        @Bean
        AuditService auditService() {
            return mock(AuditService.class);
        }

        @Bean
        Clock clock() {
            return Clock.systemDefaultZone();
        }
    }

    @Test
    void theKbBeansStartTogether() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(KbBeans.class)) {
            assertThat(context.getBean(KbService.class)).isNotNull();
            assertThat(context.getBean(KbDao.class)).isInstanceOf(JdbcKbDao.class);
            assertThat(context.getBean(KbController.class)).isNotNull();
            assertThat(context.getBean(KbManageController.class)).isNotNull();
        }
    }

    @Test
    void theServiceIsATransactionalProxySoItsAnnotationsTakeEffect() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(KbBeans.class)) {
            assertThat(AopUtils.isAopProxy(context.getBean(KbService.class))).isTrue();
        }
    }

    @Test
    void theQueryIsBuiltPerSearchAndIsNoBean() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(KbBeans.class)) {
            assertThat(context.getBeansOfType(KbQuery.class)).isEmpty();
        }
    }
}
