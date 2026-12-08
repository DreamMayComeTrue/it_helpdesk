package com.rootcause.fixdesk.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.time.Clock;

import com.rootcause.fixdesk.common.AuditService;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;

/**
 * The beans of the report package start together without a database: every class
 * has its stereotype and is built through its constructor from the three things
 * the package needs from outside (JdbcTemplate, AuditService, Clock).
 */
class ReportWiringTest {

    @Configuration
    @ComponentScan(basePackageClasses = ReportService.class)
    static class ReportBeans {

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
            return ReportFixtures.clock();
        }
    }

    @Test
    void theReportBeansStartTogether() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ReportBeans.class)) {
            assertThat(context.getBean(ReportService.class)).isInstanceOf(ReportServiceImpl.class);
            assertThat(context.getBean(ReportDao.class)).isInstanceOf(JdbcReportDao.class);
            assertThat(context.getBean(ReportController.class)).isNotNull();
        }
    }

    @Test
    void thereIsOneServiceOneDaoAndOneController() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ReportBeans.class)) {
            assertThat(context.getBeansOfType(ReportService.class)).hasSize(1);
            assertThat(context.getBeansOfType(ReportDao.class)).hasSize(1);
            assertThat(context.getBeansWithAnnotation(Controller.class)).hasSize(1);
            assertThat(context.getBeansWithAnnotation(Service.class)).hasSize(1);
            assertThat(context.getBeansWithAnnotation(Repository.class)).hasSize(1);
        }
    }

    @Test
    void theValueClassesAreBuiltPerRequestAndAreNoBeans() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ReportBeans.class)) {
            assertThat(context.getBeansOfType(ReportRange.class)).isEmpty();
            assertThat(context.getBeansOfType(ReportRangeForm.class)).isEmpty();
            assertThat(context.getBeansOfType(ExportForm.class)).isEmpty();
            assertThat(context.getBeansOfType(CsvWriter.class)).isEmpty();
        }
    }

    @Test
    void theServiceTakesTodayFromTheSharedClock() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ReportBeans.class)) {
            ReportRange range = context.getBean(ReportService.class).range(null, null);

            assertThat(range.to()).isEqualTo(ReportFixtures.TODAY);
            assertThat(range.errors()).isEmpty();
        }
    }

    @Test
    void startingThePackageReadsAndWritesNothing() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ReportBeans.class)) {
            // Spring itself calls the life-cycle methods of a bean; no statement was sent and nothing was logged.
            assertThat(mockingDetails(context.getBean(JdbcTemplate.class)).getInvocations())
                    .extracting(invocation -> invocation.getMethod().getName())
                    .noneMatch(name -> name.startsWith("query") || name.startsWith("update")
                            || name.startsWith("execute") || name.startsWith("batchUpdate") || name.startsWith("call"));
            assertThat(mockingDetails(context.getBean(AuditService.class)).getInvocations())
                    .extracting(invocation -> invocation.getMethod().getName())
                    .doesNotContain("log");
        }
    }
}
