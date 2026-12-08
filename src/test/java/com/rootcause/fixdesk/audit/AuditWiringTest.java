package com.rootcause.fixdesk.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;

import com.rootcause.fixdesk.common.AuditService;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The beans of the audit package start together without a database: every new
 * class has its stereotype, and the DAO that writes the log is still the only
 * one of its kind.
 */
class AuditWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = AuditQueryService.class)
    static class AuditBeans {

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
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
    void theAuditBeansStartTogether() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(AuditBeans.class)) {
            assertThat(context.getBean(AuditQueryService.class)).isInstanceOf(AuditQueryServiceImpl.class);
            assertThat(context.getBean(AuditQueryDao.class)).isInstanceOf(JdbcAuditQueryDao.class);
            assertThat(context.getBean(AuditController.class)).isNotNull();
        }
    }

    @Test
    void theDaoThatWritesTheLogIsStillItsOwnBeanAndTheReadingOneIsNotOfItsType() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(AuditBeans.class)) {
            assertThat(context.getBeansOfType(AuditDao.class)).hasSize(1);
            assertThat(context.getBean(AuditDao.class)).isInstanceOf(JdbcAuditDao.class);
            assertThat(context.getBeansOfType(AuditQueryDao.class)).hasSize(1);
            assertThat(context.getBean(AuditQueryDao.class)).isNotInstanceOf(AuditDao.class);
        }
    }

    @Test
    void theFilterAndTheFormAreBuiltPerRequestAndAreNoBeans() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(AuditBeans.class)) {
            assertThat(context.getBeansOfType(AuditFilter.class)).isEmpty();
            assertThat(context.getBeansOfType(AuditSearchForm.class)).isEmpty();
        }
    }
}
