package com.rootcause.fixdesk.report;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;

import org.junit.jupiter.api.Test;

/**
 * Which chart is drawn and when the page says "nothing here" is decided by the two
 * view objects, not by the templates. The counts are of tickets reported in the
 * range; the trend also counts resolutions of tickets reported before it.
 */
class ReportChartDecisionTest {

    private static final ReportRange RANGE = ReportFixtures.defaultRange();

    private static List<TrendPoint> zeros() {
        return RANGE.days().stream().map(day -> new TrendPoint(day, 0, 0)).toList();
    }

    /** The same days, with one of them changed. */
    private static List<TrendPoint> with(int index, long created, long resolved) {
        List<TrendPoint> points = new ArrayList<>(zeros());
        points.set(index, new TrendPoint(points.get(index).day(), created, resolved));
        return points;
    }

    private static TechnicianPerformance performance(long assigned, List<TrendPoint> trend) {
        return new TechnicianPerformance(RANGE, assigned, List.of(), trend, new RatingSummary(null, 0));
    }

    private static AdminDashboard dashboard(long total, List<TrendPoint> trend) {
        return new AdminDashboard(RANGE, total, List.of(), List.of(), List.of(), List.of(), trend, List.of(),
                new RatingSummary(null, 0));
    }

    // ---- the technician ----

    @Test
    void aTechnicianWithNothingInTheRangeGetsNoChartAndTheEmptyState() {
        TechnicianPerformance nothing = performance(0, zeros());

        assertThat(nothing.statusChart()).isFalse();
        assertThat(nothing.trendChart()).isFalse();
        assertThat(nothing.nothingToShow()).isTrue();
        // No day at all is nothing too.
        assertThat(performance(0, List.of()).nothingToShow()).isTrue();
    }

    @Test
    void aTechnicianWithResolutionsOnlyGetsTheTrendChartAndNoEmptyState() {
        // On the first day, in the middle and on the last day of the range.
        for (int day : new int[] {0, 14, 29}) {
            TechnicianPerformance resolvedOnly = performance(0, with(day, 0, 1));

            assertThat(resolvedOnly.statusChart()).as("day " + day).isFalse();
            assertThat(resolvedOnly.trendChart()).as("day " + day).isTrue();
            assertThat(resolvedOnly.nothingToShow()).as("day " + day).isFalse();
        }
    }

    @Test
    void aTechnicianWithTicketsAndResolutionsGetsBothCharts() {
        TechnicianPerformance both = performance(4, with(26, 0, 1));

        assertThat(both.statusChart()).isTrue();
        assertThat(both.trendChart()).isTrue();
        assertThat(both.nothingToShow()).isFalse();
    }

    @Test
    void aTechnicianWithTicketsButNoResolutionGetsTheStatusChartOnly() {
        TechnicianPerformance ticketsOnly = performance(2, zeros());

        assertThat(ticketsOnly.statusChart()).isTrue();
        assertThat(ticketsOnly.trendChart()).isFalse();
        assertThat(ticketsOnly.nothingToShow()).isFalse();
    }

    @Test
    void theCreatedSeriesIsNotPartOfTheTechniciansTrend() {
        // The page does not show it, so it cannot be the reason to draw a chart.
        assertThat(performance(0, with(3, 5, 0)).trendChart()).isFalse();
    }

    // ---- the admin ----

    @Test
    void aDashboardWithNothingInTheRangeGetsNoChartAndTheEmptyState() {
        AdminDashboard nothing = dashboard(0, zeros());

        assertThat(nothing.countCharts()).isFalse();
        assertThat(nothing.trendChart()).isFalse();
        assertThat(nothing.nothingToShow()).isTrue();
    }

    @Test
    void aDashboardWithResolutionsOnlyGetsTheTrendChartAndNoEmptyState() {
        AdminDashboard resolvedOnly = dashboard(0, with(29, 0, 2));

        assertThat(resolvedOnly.countCharts()).isFalse();
        assertThat(resolvedOnly.trendChart()).isTrue();
        assertThat(resolvedOnly.nothingToShow()).isFalse();
    }

    @Test
    void aDashboardWithTicketsGetsEveryChart() {
        AdminDashboard both = dashboard(7, with(29, 7, 2));
        AdminDashboard createdOnly = dashboard(7, with(29, 7, 0));

        assertThat(both.countCharts()).isTrue();
        assertThat(both.trendChart()).isTrue();
        assertThat(both.nothingToShow()).isFalse();
        assertThat(createdOnly.trendChart()).isTrue();
        assertThat(createdOnly.nothingToShow()).isFalse();
    }

    // ---- through the service ----

    @Test
    void theServiceGivesATechnicianWithResolutionsOnlyATrendToDraw() {
        ReportDao dao = mock(ReportDao.class);
        ReportServiceImpl service = new ReportServiceImpl(dao, mock(AuditService.class), ReportFixtures.clock());
        // No ticket reported in the range is assigned; two reported earlier were resolved in it.
        when(dao.myResolvedPerDay(anyLong(), any(), any(), anyInt()))
                .thenReturn(List.of(new DayCount(ReportFixtures.TODAY.minusDays(1), 2)));

        TechnicianPerformance mine = service.myPerformance(TECH, RANGE, "ip");

        assertThat(mine.assigned()).isZero();
        assertThat(mine.statusChart()).isFalse();
        assertThat(mine.trendChart()).isTrue();
        assertThat(mine.nothingToShow()).isFalse();
    }

    @Test
    void theServiceGivesAnAdminWithResolutionsOnlyATrendToDraw() {
        ReportDao dao = mock(ReportDao.class);
        ReportServiceImpl service = new ReportServiceImpl(dao, mock(AuditService.class), ReportFixtures.clock());
        when(dao.resolvedPerDay(any(), any(), anyInt()))
                .thenReturn(List.of(new DayCount(ReportFixtures.TODAY, 1)));

        AdminDashboard all = service.adminDashboard(ADMIN, RANGE, "ip");

        assertThat(all.total()).isZero();
        assertThat(all.countCharts()).isFalse();
        assertThat(all.trendChart()).isTrue();
        assertThat(all.nothingToShow()).isFalse();
    }

    @Test
    void theFixturesOfAnEmptyDatabaseHaveNothingToShow() {
        assertThat(ReportFixtures.emptyDashboard().nothingToShow()).isTrue();
        assertThat(ReportFixtures.emptyPerformance().nothingToShow()).isTrue();
    }

    // ---- the templates ask the view objects ----

    @Test
    void theTemplatesDoNoArithmeticToDecideWhatToDraw() throws IOException {
        Path templates = Path.of("src/main/resources/templates/report");
        String dashboard = Files.readString(templates.resolve("dashboard.html"));
        String performance = Files.readString(templates.resolve("performance.html"));

        assertThat(dashboard).contains("th:with=\"charts=${dashboard.countCharts()}\"")
                .contains("th:with=\"charts=${dashboard.trendChart()}\"")
                .contains("th:if=\"${dashboard.nothingToShow()}\"")
                .doesNotContain("dashboard.total > 0").doesNotContain("dashboard.total == 0");
        assertThat(performance).contains("th:with=\"charts=${performance.statusChart()}\"")
                .contains("th:with=\"charts=${performance.trendChart()}\"")
                .contains("th:if=\"${performance.nothingToShow()}\"")
                .doesNotContain("performance.assigned > 0").doesNotContain("performance.assigned == 0");
    }
}
