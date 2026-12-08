package com.rootcause.fixdesk.report;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The rules of the reports with a mocked DAO: who may see what, how counts are filled in, what a download holds. */
class ReportServiceImplTest {

    private static final String IP = "10.0.0.7";
    private static final LocalDate TODAY = ReportFixtures.TODAY;
    private static final ReportRange RANGE = ReportFixtures.defaultRange();
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 9, 0, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 12, 9, 0, 0);

    private final ReportDao dao = mock(ReportDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ReportServiceImpl service = new ReportServiceImpl(dao, audit, ReportFixtures.clock());

    private static CountRow counted(String key, long count) {
        return new CountRow(key, key, count, null);
    }

    private static TicketExportRow ticket(long id, String title) {
        return new TicketExportRow(id, LocalDateTime.of(2026, 12, 1, 9, 5), title, "Network", "Block A",
                "Computer Lab 1", "CLOSED", "HIGH", "RULES", "NONE", "Farid", LocalDateTime.of(2026, 12, 2, 13, 5), 4);
    }

    private static List<String> lines(CsvFile file) {
        byte[] body = file.body();
        String text = new String(body, 3, body.length - 3, StandardCharsets.UTF_8);
        return Arrays.asList(text.split("\r\n"));
    }

    private String auditDetail() {
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(ADMIN.id()), eq("REPORT_EXPORTED"), any(), any(), detail.capture(), eq(IP));
        return detail.getValue();
    }

    // ---- the range ----

    @Test
    void theRangeTakesTodayFromTheClock() {
        ReportRange range = service.range(null, null);

        assertThat(range.to()).isEqualTo(TODAY);
        assertThat(range.from()).isEqualTo(TODAY.minusDays(29));
        // Tomorrow by the clock is refused.
        assertThat(service.range("2026-12-01", "2026-12-09").errors()).containsExactly(ReportRange.TO_IN_FUTURE);
        assertThat(service.range("2026-12-01", "2026-12-08").errors()).isEmpty();
    }

    // ---- the dashboard ----

    @Test
    void statusRowsAreFilledWithZerosInTheFixedOrderWithTheirColours() {
        when(dao.statusCounts(START, END)).thenReturn(List.of(counted("CLOSED", 6), counted("OPEN", 8)));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.byStatus()).containsExactly(
                new CountRow("OPEN", "Open", 8, "primary"),
                new CountRow("IN_PROGRESS", "In progress", 0, "warning"),
                new CountRow("RESOLVED", "Resolved", 0, "info"),
                new CountRow("CLOSED", "Closed", 6, "success"),
                new CountRow("CANCELLED", "Cancelled", 0, "secondary"));
        assertThat(dashboard.total()).isEqualTo(14);
    }

    @Test
    void priorityRowsAreFilledWithZerosInTheFixedOrderWithTheirColours() {
        when(dao.priorityCounts(START, END)).thenReturn(List.of(counted("LOW", 3), counted("CRITICAL", 1)));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.byPriority()).containsExactly(
                new CountRow("CRITICAL", "Critical", 1, "danger"),
                new CountRow("HIGH", "High", 0, "warning"),
                new CountRow("MEDIUM", "Medium", 0, "info"),
                new CountRow("LOW", "Low", 3, "success"),
                new CountRow("PENDING", "Pending", 0, "secondary"));
    }

    @Test
    void allFourSourcesAlwaysAppearSoAiShowsAsZero() {
        when(dao.sourceCounts(START, END)).thenReturn(List.of(counted("RULES", 16), counted("ADMIN", 1),
                counted(null, 2)));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.bySource()).containsExactly(
                new CountRow("AI", "AI", 0, "primary"),
                new CountRow("RULES", "Rules", 16, "info"),
                new CountRow("ADMIN", "Admin", 1, "warning"),
                new CountRow("NOT_ASSESSED", "Not assessed yet", 2, "secondary"));
    }

    @Test
    void aCountWithAKeyThatIsNotKnownIsLeftOut() {
        when(dao.statusCounts(START, END)).thenReturn(List.of(counted("OPEN", 2), counted("ARCHIVED", 9),
                counted("open", 4)));
        when(dao.sourceCounts(START, END)).thenReturn(List.of(counted("VOICE", 5)));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.byStatus()).extracting(CountRow::key)
                .containsExactly("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED");
        assertThat(dashboard.byStatus()).extracting(CountRow::count).containsExactly(2L, 0L, 0L, 0L, 0L);
        // The total is the sum of the rows that are shown.
        assertThat(dashboard.total()).isEqualTo(2);
        assertThat(dashboard.bySource()).extracting(CountRow::count).containsExactly(0L, 0L, 0L, 0L);
    }

    @Test
    void theTrendHasOnePointForEveryDayOfTheRangeAndZeroForADayWithNothing() {
        when(dao.createdPerDay(START, END, 400)).thenReturn(List.of(new DayCount(TODAY, 7),
                new DayCount(TODAY.minusDays(2), 1)));
        when(dao.resolvedPerDay(START, END, 400)).thenReturn(List.of(new DayCount(TODAY.minusDays(3), 2)));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.trend()).hasSize(30);
        assertThat(dashboard.trend()).extracting(TrendPoint::day).containsExactlyElementsOf(RANGE.days());
        assertThat(dashboard.trend().get(29)).isEqualTo(new TrendPoint(TODAY, 7, 0));
        assertThat(dashboard.trend().get(27)).isEqualTo(new TrendPoint(TODAY.minusDays(2), 1, 0));
        assertThat(dashboard.trend().get(26)).isEqualTo(new TrendPoint(TODAY.minusDays(3), 0, 2));
        assertThat(dashboard.trend().get(0)).isEqualTo(new TrendPoint(TODAY.minusDays(29), 0, 0));
        assertThat(dashboard.trend().stream().mapToLong(TrendPoint::created).sum()).isEqualTo(8);
    }

    @Test
    void aDayOutsideTheRangeNeverBecomesAPointOfTheTrend() {
        when(dao.createdPerDay(START, END, 400)).thenReturn(List.of(new DayCount(TODAY.plusDays(1), 5),
                new DayCount(TODAY.minusDays(30), 5)));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.trend()).hasSize(30).allMatch(point -> point.created() == 0);
    }

    @Test
    void categoriesStaffAndTheRatingComeFromTheDaoWithTheirLimits() {
        List<CountRow> categories = List.of(counted("Account", 2), counted("Network", 5));
        List<StaffRow> staff = List.of(new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 0, 4, 4.0, 2));
        when(dao.categoryCounts(START, END, 50)).thenReturn(categories);
        when(dao.staff(START, END, 200)).thenReturn(staff);
        when(dao.rating(START, END)).thenReturn(new RatingSummary(3.6, 5));

        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.byCategory()).isEqualTo(categories);
        assertThat(dashboard.staff()).isEqualTo(staff);
        assertThat(dashboard.rating()).isEqualTo(new RatingSummary(3.6, 5));
        assertThat(dashboard.range()).isSameAs(RANGE);
        verify(dao).categoryCounts(START, END, 50);
        verify(dao).staff(START, END, 200);
        verify(dao).createdPerDay(START, END, 400);
        verify(dao).resolvedPerDay(START, END, 400);
    }

    @Test
    void anEmptyDatabaseGivesZerosNoStaffAndNoRating() {
        AdminDashboard dashboard = service.adminDashboard(ADMIN, RANGE, IP);

        assertThat(dashboard.total()).isZero();
        assertThat(dashboard.byStatus()).hasSize(5).allMatch(row -> row.count() == 0);
        assertThat(dashboard.byPriority()).hasSize(5);
        assertThat(dashboard.bySource()).hasSize(4);
        assertThat(dashboard.byCategory()).isEmpty();
        assertThat(dashboard.staff()).isEmpty();
        assertThat(dashboard.rating()).isEqualTo(new RatingSummary(null, 0));
        assertThat(dashboard.rating().averageLabel()).isEqualTo("No ratings yet");
    }

    @Test
    void openingTheDashboardWritesNothing() {
        service.adminDashboard(ADMIN, RANGE, IP);

        verifyNoInteractions(audit);
        // Admin queries only: none of the queries that are for one person.
        verify(dao, never()).myStatusCounts(anyLong(), any(), any());
        verify(dao, never()).myResolvedPerDay(anyLong(), any(), any(), anyInt());
        verify(dao, never()).myRating(anyLong(), any(), any());
        verify(dao, never()).ticketsForExport(any(), any(), anyInt());
    }

    @Test
    void aTechnicianOrAUserAskingForTheDashboardIsRefusedAndAudited() {
        for (SessionUser who : List.of(TECH, USER)) {
            assertThatThrownBy(() -> service.adminDashboard(who, RANGE, IP)).isInstanceOf(ForbiddenException.class);

            verify(audit).log(who.id(), "ACCESS_DENIED", null, null, "reports dashboard", IP);
        }
        // Refused before anything was read.
        verifyNoInteractions(dao);
    }

    @Test
    void nobodyLoggedInIsRefusedWithoutAnAuditRow() {
        assertThatThrownBy(() -> service.adminDashboard(null, RANGE, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.myPerformance(null, RANGE, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.export(null, "summary", RANGE, IP)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(dao, audit);
    }

    // ---- a technician's own performance ----

    @Test
    void myPerformancePassesTheIdOfThePersonInTheSessionToEveryQuery() {
        when(dao.myStatusCounts(20, START, END)).thenReturn(List.of(counted("CLOSED", 3), counted("RESOLVED", 1)));
        when(dao.myResolvedPerDay(20, START, END, 400)).thenReturn(List.of(new DayCount(TODAY.minusDays(3), 1)));
        when(dao.myRating(20, START, END)).thenReturn(new RatingSummary(4.0, 2));

        TechnicianPerformance performance = service.myPerformance(TECH, RANGE, IP);

        verify(dao).myStatusCounts(TECH.id(), START, END);
        verify(dao).myResolvedPerDay(TECH.id(), START, END, 400);
        verify(dao).myRating(TECH.id(), START, END);
        // Those three and nothing else: no query that reads everybody's tickets.
        verifyNoMoreInteractions(dao);
        verifyNoInteractions(audit);
        assertThat(performance.assigned()).isEqualTo(4);
        assertThat(performance.resolved()).isEqualTo(4);
        assertThat(performance.rating()).isEqualTo(new RatingSummary(4.0, 2));
        assertThat(performance.byStatus()).extracting(CountRow::key)
                .containsExactly("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED");
        assertThat(performance.byStatus()).extracting(CountRow::count).containsExactly(0L, 0L, 1L, 3L, 0L);
    }

    @Test
    void anotherTechnicianGetsTheirOwnNumbers() {
        SessionUser other = new SessionUser(21, "Tan Mei Ling", Role.TECHNICIAN);

        service.myPerformance(other, RANGE, IP);

        verify(dao).myStatusCounts(21, START, END);
        verify(dao).myResolvedPerDay(21, START, END, 400);
        verify(dao).myRating(21, START, END);
        verifyNoMoreInteractions(dao);
    }

    @Test
    void theTechniciansTrendCountsResolutionsOnlyOnePointPerDay() {
        when(dao.myResolvedPerDay(20, START, END, 400)).thenReturn(List.of(new DayCount(TODAY.minusDays(3), 1),
                new DayCount(TODAY.minusDays(9), 2)));

        TechnicianPerformance performance = service.myPerformance(TECH, RANGE, IP);

        assertThat(performance.trend()).hasSize(30).allMatch(point -> point.created() == 0);
        assertThat(performance.trend().get(26).resolved()).isEqualTo(1);
        assertThat(performance.trend().get(20).resolved()).isEqualTo(2);
        assertThat(performance.trend().stream().mapToLong(TrendPoint::resolved).sum()).isEqualTo(3);
    }

    @Test
    void aTechnicianWithoutTicketsGetsZerosAndNoRating() {
        TechnicianPerformance performance = service.myPerformance(TECH, RANGE, IP);

        assertThat(performance.assigned()).isZero();
        assertThat(performance.resolved()).isZero();
        assertThat(performance.rating().averageLabel()).isEqualTo("No ratings yet");
    }

    @Test
    void anAdminOrAUserAskingForAPerformancePageIsRefusedAndAudited() {
        for (SessionUser who : List.of(ADMIN, USER)) {
            assertThatThrownBy(() -> service.myPerformance(who, RANGE, IP)).isInstanceOf(ForbiddenException.class);

            verify(audit).log(who.id(), "ACCESS_DENIED", null, null, "reports performance", IP);
        }
        verifyNoInteractions(dao);
    }

    // ---- the download ----

    @Test
    void theTicketListHasTheHeaderAndOneLinePerTicketWithoutTheReporter() {
        when(dao.ticketsForExport(START, END, 5001)).thenReturn(List.of(ticket(101, "Projector flickers"),
                new TicketExportRow(7, LocalDateTime.of(2026, 12, 8, 8, 0), "Lift stuck", "Facilities / Access",
                        "Block A", "Lift", "OPEN", "PENDING", null, "NONE", null, null, null)));

        CsvFile file = service.export(ADMIN, "tickets", RANGE, IP);

        assertThat(lines(file)).containsExactly(
                "\"id\",\"created_at\",\"title\",\"category\",\"building\",\"location\",\"status\",\"priority\","
                        + "\"priority_source\",\"urgency_level\",\"assignee\",\"closed_at\",\"rating\"",
                "\"101\",\"2026-12-01 09:05\",\"Projector flickers\",\"Network\",\"Block A\",\"Computer Lab 1\","
                        + "\"CLOSED\",\"HIGH\",\"RULES\",\"NONE\",\"Farid\",\"2026-12-02 13:05\",\"4\"",
                "\"7\",\"2026-12-08 08:00\",\"Lift stuck\",\"Facilities / Access\",\"Block A\",\"Lift\",\"OPEN\","
                        + "\"PENDING\",\"\",\"NONE\",\"\",\"\",\"\"");
        assertThat(file.filename()).isEqualTo("fixdesk-tickets-2026-11-09-to-2026-12-08.csv");
        assertThat(lines(file).get(0)).doesNotContain("reporter").doesNotContain("ip").doesNotContain("email");
    }

    @Test
    void aTitleThatIsAFormulaIsExportedAsText() {
        when(dao.ticketsForExport(START, END, 5001))
                .thenReturn(List.of(ticket(8, "=HYPERLINK(\"http://example.invalid\",\"x\")")));

        CsvFile file = service.export(ADMIN, "tickets", RANGE, IP);

        assertThat(lines(file).get(1)).contains("\"'=HYPERLINK(\"\"http://example.invalid\"\",\"\"x\"\")\"")
                .doesNotContain(",\"=HYPERLINK").doesNotContain(",=HYPERLINK");
    }

    @Test
    void aSuccessfulExportIsAuditedWithTheTypeTheDatesAndTheRowCountOnly() {
        when(dao.ticketsForExport(START, END, 5001))
                .thenReturn(List.of(ticket(101, "Projector flickers"), ticket(102, "Cannot log in")));

        service.export(ADMIN, "tickets", RANGE, IP);

        String detail = auditDetail();
        assertThat(detail).matches("type=\\w+ from=\\d{4}-\\d{2}-\\d{2} to=\\d{4}-\\d{2}-\\d{2} rows=\\d+");
        assertThat(detail).isEqualTo("type=tickets from=2026-11-09 to=2026-12-08 rows=2");
        // No title, no name, nothing of a ticket.
        assertThat(detail).doesNotContain("Projector").doesNotContain("Farid").doesNotContain("Network");
        verify(audit).log(ADMIN.id(), "REPORT_EXPORTED", null, null, detail, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void exactly5000TicketsAreExported() {
        when(dao.ticketsForExport(START, END, 5001)).thenReturn(Collections.nCopies(5000, ticket(1, "Same")));

        CsvFile file = service.export(ADMIN, "tickets", RANGE, IP);

        assertThat(lines(file)).hasSize(5001);
        assertThat(auditDetail()).endsWith("rows=5000");
    }

    @Test
    void whenTheDaoReturns5001RowsTheExportIsRefusedAndNothingIsAudited() {
        when(dao.ticketsForExport(START, END, 5001)).thenReturn(Collections.nCopies(5001, ticket(1, "Same")));

        assertThatThrownBy(() -> service.export(ADMIN, "tickets", RANGE, IP))
                .isInstanceOf(ExportTooLargeException.class);

        // One more than a file holds is asked for, so "too many" is known without counting the table.
        verify(dao).ticketsForExport(START, END, 5001);
        verifyNoInteractions(audit);
    }

    @Test
    void theSummaryListsEveryFigureOfTheDashboardAndSaysFalseAlarmsAreNotRecorded() {
        when(dao.statusCounts(START, END)).thenReturn(List.of(counted("OPEN", 8), counted("CLOSED", 6)));
        when(dao.priorityCounts(START, END)).thenReturn(List.of(counted("HIGH", 14)));
        when(dao.categoryCounts(START, END, 50)).thenReturn(List.of(counted("Network", 14)));
        when(dao.sourceCounts(START, END)).thenReturn(List.of(counted("RULES", 13), counted("ADMIN", 1)));
        when(dao.staff(START, END, 200)).thenReturn(List.of(
                new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 0, 4, 4.0, 2),
                new StaffRow(21, "Kumar", "TECHNICIAN", true, 1, 1, 0, null, 0)));
        when(dao.rating(START, END)).thenReturn(new RatingSummary(3.6, 5));

        CsvFile file = service.export(ADMIN, "summary", RANGE, IP);

        assertThat(lines(file)).containsExactly(
                "\"section\",\"label\",\"value\"",
                "\"Status\",\"Open\",\"8\"",
                "\"Status\",\"In progress\",\"0\"",
                "\"Status\",\"Resolved\",\"0\"",
                "\"Status\",\"Closed\",\"6\"",
                "\"Status\",\"Cancelled\",\"0\"",
                "\"Priority\",\"Critical\",\"0\"",
                "\"Priority\",\"High\",\"14\"",
                "\"Priority\",\"Medium\",\"0\"",
                "\"Priority\",\"Low\",\"0\"",
                "\"Priority\",\"Pending\",\"0\"",
                "\"Category\",\"Network\",\"14\"",
                "\"Source\",\"AI\",\"0\"",
                "\"Source\",\"Rules\",\"13\"",
                "\"Source\",\"Admin\",\"1\"",
                "\"Source\",\"Not assessed yet\",\"0\"",
                "\"Staff assigned\",\"Farid\",\"4\"",
                "\"Staff resolved\",\"Farid\",\"4\"",
                "\"Staff average rating\",\"Farid\",\"4.0\"",
                "\"Staff assigned\",\"Kumar\",\"1\"",
                "\"Staff resolved\",\"Kumar\",\"0\"",
                "\"Staff average rating\",\"Kumar\",\"none\"",
                "\"Rating\",\"average\",\"3.6\"",
                "\"Rating\",\"count\",\"5\"",
                "\"False alarms\",\"count\",\"not recorded\"",
                "\"Range\",\"from\",\"2026-11-09\"",
                "\"Range\",\"to\",\"2026-12-08\"");
        assertThat(file.filename()).isEqualTo("fixdesk-summary-2026-11-09-to-2026-12-08.csv");
        assertThat(auditDetail()).isEqualTo("type=summary from=2026-11-09 to=2026-12-08 rows=26");
        // The summary never reads the ticket list.
        verify(dao, never()).ticketsForExport(any(), any(), anyInt());
    }

    @Test
    void theSummaryOfAnEmptyRangeSaysNoneForTheRating() {
        CsvFile file = service.export(ADMIN, "summary", RANGE, IP);

        assertThat(lines(file)).contains("\"Rating\",\"average\",\"none\"", "\"Rating\",\"count\",\"0\"",
                "\"False alarms\",\"count\",\"not recorded\"");
    }

    @Test
    void aCategoryNameThatIsAFormulaIsNeutralisedInTheSummaryToo() {
        when(dao.categoryCounts(START, END, 50)).thenReturn(List.of(counted("@SUM(1)", 1)));
        when(dao.staff(START, END, 200)).thenReturn(List.of(
                new StaffRow(20, "=cmd|' /C calc'!A0", "TECHNICIAN", true, 0, 0, 0, null, 0)));

        CsvFile file = service.export(ADMIN, "summary", RANGE, IP);

        assertThat(lines(file)).contains("\"Category\",\"'@SUM(1)\",\"1\"",
                "\"Staff assigned\",\"'=cmd|' /C calc'!A0\",\"0\"");
    }

    @Test
    void theFileNameIsBuiltFromTheTypeAndTheValidatedDatesOnly() {
        ReportRange october = ReportFixtures.range("2026-10-01", "2026-10-31");

        CsvFile file = service.export(ADMIN, "summary", october, IP);

        assertThat(file.filename()).isEqualTo("fixdesk-summary-2026-10-01-to-2026-10-31.csv")
                .matches("fixdesk-(summary|tickets)-\\d{4}-\\d{2}-\\d{2}-to-\\d{4}-\\d{2}-\\d{2}\\.csv");
        verify(dao).statusCounts(LocalDateTime.of(2026, 10, 1, 0, 0), LocalDateTime.of(2026, 11, 1, 0, 0));
    }

    @Test
    void anUnknownExportTypeIsRefusedBeforeAnythingIsRead() {
        List<String> unknown = new ArrayList<>(List.of("pdf", "", "SUMMARY", "Tickets", " summary", "summary ",
                "tickets;summary", "../summary", "summary\r\nX-Injected: 1"));
        unknown.add(null);
        for (String type : unknown) {
            assertThatThrownBy(() -> service.export(ADMIN, type, RANGE, IP)).as("type " + type)
                    .isInstanceOf(InvalidExportException.class);
        }

        verifyNoInteractions(dao, audit);
    }

    @Test
    void aRangeWhoseDatesWereRefusedIsNeverExportedAsTheDefaultRange() {
        ReportRange refused = ReportFixtures.range("2026-12-08", "2026-12-07");
        assertThat(refused.errors()).isNotEmpty();

        assertThatThrownBy(() -> service.export(ADMIN, "tickets", refused, IP))
                .isInstanceOf(InvalidExportException.class);
        assertThatThrownBy(() -> service.export(ADMIN, "summary", null, IP))
                .isInstanceOf(InvalidExportException.class);

        verifyNoInteractions(dao, audit);
    }

    @Test
    void aFaultOfTheDaoOrOfTheAuditCallIsNotReportedAsAnInvalidExport() {
        when(dao.ticketsForExport(any(), any(), anyInt())).thenThrow(new IllegalArgumentException("mapper"));

        assertThatThrownBy(() -> service.export(ADMIN, "tickets", RANGE, IP))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .isNotInstanceOf(InvalidExportException.class);

        doThrow(new IllegalArgumentException("audit")).when(audit).log(any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.export(ADMIN, "summary", RANGE, IP))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("audit");
    }

    @Test
    void aTechnicianOrAUserAskingForAnExportIsRefusedAndAuditedWhateverTheyAskFor() {
        for (SessionUser who : List.of(TECH, USER)) {
            assertThatThrownBy(() -> service.export(who, "tickets", RANGE, IP))
                    .isInstanceOf(ForbiddenException.class);
            // The role is checked first: a wrong type does not turn the refusal into "invalid".
            assertThatThrownBy(() -> service.export(who, "pdf", RANGE, IP)).isInstanceOf(ForbiddenException.class);

            verify(audit, org.mockito.Mockito.times(2))
                    .log(who.id(), "ACCESS_DENIED", null, null, "reports export", IP);
        }
        verifyNoInteractions(dao);
        verify(audit, never()).log(any(), eq("REPORT_EXPORTED"), any(), any(), any(), any());
    }

    // ---- labels ----

    @Test
    void aMeanIsShownWithOneDecimalAndAPoint() {
        assertThat(new RatingSummary(3.6, 5).averageLabel()).isEqualTo("3.6");
        assertThat(new RatingSummary(4.0, 2).averageLabel()).isEqualTo("4.0");
        assertThat(new RatingSummary(3.25, 4).averageLabel()).isIn("3.2", "3.3");
        assertThat(new RatingSummary(null, 0).averageLabel()).isEqualTo("No ratings yet");
        assertThat(new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 0, 4, 4.0, 2).averageLabel()).isEqualTo("4.0");
        assertThat(new StaffRow(21, "Kumar", "TECHNICIAN", true, 1, 0, 1, null, 0).averageLabel())
                .isEqualTo("No ratings yet");
    }

    @Test
    void theExportTypesAreAnExactWhitelist() {
        assertThat(ExportType.of("summary")).contains(ExportType.SUMMARY);
        assertThat(ExportType.of("tickets")).contains(ExportType.TICKETS);
        assertThat(ExportType.of("Summary")).isEmpty();
        assertThat(ExportType.of("pdf")).isEmpty();
        assertThat(ExportType.of(null)).isEmpty();
        assertThat(ExportType.values()).extracting(ExportType::key).containsExactly("summary", "tickets");
    }
}
