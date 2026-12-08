package com.rootcause.fixdesk.report;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** Independent edge cases for ReportRange, CsvWriter, RatingSummary and ReportServiceImpl. */
class ReportEdgeCasesQaTest {

    private static final LocalDate TODAY = ReportFixtures.TODAY;
    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

    // ---------------------------------------------------------------- ReportRange

    private static ReportRange parse(String from, String to) {
        return ReportRange.parse(from, to, TODAY);
    }

    private static void assertDefault(ReportRange r) {
        assertThat(r.errors()).isNotEmpty();
        assertThat(r.from()).isEqualTo(TODAY.minusDays(29));
        assertThat(r.to()).isEqualTo(TODAY);
    }

    @Test
    void todayAloneAsBothEndsIsAOneDayRange() {
        ReportRange r = parse("2026-12-08", "2026-12-08");
        assertThat(r.errors()).isEmpty();
        assertThat(r.days()).containsExactly(TODAY);
        assertThat(r.start()).isEqualTo(LocalDateTime.of(2026, 12, 8, 0, 0));
        assertThat(r.endExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 9, 0, 0));
    }

    @Test
    void tomorrowAsStartOrEndIsRefused() {
        assertDefault(parse("2026-12-09", "2026-12-09"));
        assertDefault(parse("2026-12-09", null));
        assertDefault(parse(null, "2026-12-09"));
    }

    @Test
    void theFirstOf2020IsAcceptedAndTheDayBeforeIsRefused() {
        ReportRange r = ReportRange.parse("2020-01-01", "2020-12-31", LocalDate.of(2021, 6, 1));
        assertThat(r.errors()).isEmpty();
        assertThat(r.days()).hasSize(366); // 2020 is a leap year
        assertThat(ReportRange.parse("2019-12-31", "2020-01-01", LocalDate.of(2021, 6, 1)).errors())
                .containsExactly(ReportRange.FROM_TOO_EARLY);
    }

    @Test
    void exactly366DaysIsTheLimitAnd367IsRefused() {
        ReportRange ok = parse(TODAY.minusDays(365).toString(), TODAY.toString());
        assertThat(ok.errors()).isEmpty();
        assertThat(ok.days()).hasSize(366);
        assertThat(parse(TODAY.minusDays(366).toString(), TODAY.toString()).errors())
                .containsExactly(ReportRange.TOO_LONG);
    }

    @Test
    void aLeapDayExistsOnlyInALeapYear() {
        ReportRange leap = ReportRange.parse("2024-02-28", "2024-03-01", TODAY);
        assertThat(leap.errors()).isEmpty();
        assertThat(leap.days()).containsExactly(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 2, 29),
                LocalDate.of(2024, 3, 1));
        assertThat(parse("2025-02-29", "2025-03-01").errors()).containsExactly(ReportRange.FROM_INVALID);
    }

    @Test
    void onlyAStartGivenRunsToTodayAndAStartTooFarBackIsTooLong() {
        ReportRange r = parse("2026-12-01", null);
        assertThat(r.errors()).isEmpty();
        assertThat(r.from()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(r.to()).isEqualTo(TODAY);
        assertThat(parse("2025-01-01", "").errors()).containsExactly(ReportRange.TOO_LONG);
    }

    @Test
    void onlyAnEndGivenStartsAtTheDefaultStartAndAnEndBeforeThatIsRefused() {
        ReportRange r = parse(null, "2026-12-01");
        assertThat(r.errors()).isEmpty();
        assertThat(r.from()).isEqualTo(TODAY.minusDays(29));
        assertThat(r.to()).isEqualTo(LocalDate.of(2026, 12, 1));
        // The default start is 2026-11-09: an end on 2026-11-09 is still a one-day range, 2026-11-08 is not.
        assertThat(parse(null, "2026-11-09").errors()).isEmpty();
        assertDefault(parse(null, "2026-11-08"));
    }

    @Test
    void asciiSpacesAndTabsAroundADateAreRemoved() {
        ReportRange r = parse("  2026-12-01\t", "\n2026-12-08 ");
        assertThat(r.errors()).isEmpty();
        assertThat(r.from()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-2-3", "20261208", "2026/12/08", "08-12-2026", "2026-12-08T00:00", "+2026-12-08",
            "2026-12-081", "x2026-12-08", "2026-12-8", "2026-1208", "٢٠٢٦-12-08",
            "２０２６-12-08", "2026-12-08\u0000", "0000-00-00", "9999-12-31x", "-2026-12-08",
            "2026-12-08'; DROP TABLE tickets; --"})
    void anythingThatIsNotAStrictIsoDateIsRefusedAndNeverRepeated(String bad) {
        ReportRange r = parse(bad, "2026-12-08");
        assertDefault(r);
        assertThat(String.join(" ", r.errors())).doesNotContain(bad.strip());
    }

    @Test
    void aVeryLongValueIsRefusedWithoutParsing() {
        String huge = "2".repeat(100_000);
        assertDefault(parse(huge, huge));
        assertThat(parse(huge, huge).errors()).containsExactly(ReportRange.FROM_INVALID, ReportRange.TO_INVALID);
    }

    @Test
    void aFutureYearFarAheadIsRefusedAsInTheFuture() {
        assertThat(parse("2026-12-01", "9999-12-31").errors()).contains(ReportRange.TO_IN_FUTURE);
    }

    // ---------------------------------------------------------------- the clock

    /** A clock that counts how often it is read. */
    private static final class CountingClock extends Clock {
        private final Instant instant;
        final AtomicInteger reads = new AtomicInteger();

        CountingClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            reads.incrementAndGet();
            return instant;
        }
    }

    @Test
    void oneSecondBeforeMidnightIsStillTodayAndMidnightIsTheNextDay() {
        Instant late = LocalDateTime.of(2026, 12, 8, 23, 59, 59).atZone(ZONE).toInstant();
        ReportServiceImpl before = new ReportServiceImpl(mock(ReportDao.class), mock(AuditService.class),
                Clock.fixed(late, ZONE));
        ReportServiceImpl after = new ReportServiceImpl(mock(ReportDao.class), mock(AuditService.class),
                Clock.fixed(late.plusSeconds(1), ZONE));

        assertThat(before.range(null, null).to()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(after.range(null, null).to()).isEqualTo(LocalDate.of(2026, 12, 9));
        // A date valid before midnight ("tomorrow" seen just after midnight) is accepted after it.
        assertThat(before.range(null, "2026-12-09").errors()).containsExactly(ReportRange.TO_IN_FUTURE);
        assertThat(after.range(null, "2026-12-09").errors()).isEmpty();
    }

    @Test
    void theClockIsReadOnlyByRangeSoOneRequestUsesOneToday() {
        CountingClock clock = new CountingClock(LocalDateTime.of(2026, 12, 8, 23, 59, 59).atZone(ZONE).toInstant());
        ReportServiceImpl service = new ReportServiceImpl(mock(ReportDao.class), mock(AuditService.class), clock);

        ReportRange range = service.range(null, null);
        int afterRange = clock.reads.get();
        service.adminDashboard(ADMIN, range, "ip");
        service.myPerformance(TECH, range, "ip");
        service.export(ADMIN, "summary", range, "ip");
        service.export(ADMIN, "tickets", range, "ip");

        assertThat(clock.reads.get()).as("no second reading of the clock after range()").isEqualTo(afterRange);
    }

    // ---------------------------------------------------------------- CsvWriter

    @ParameterizedTest
    @ValueSource(strings = {"=", "+", "-", "@", "\t", "\r"})
    void aCellOfOnlyADangerousCharacterIsNeutralised(String c) {
        assertThat(CsvWriter.cell(c)).isEqualTo("\"'" + c + "\"");
    }

    @Test
    void everyDangerousFirstCharacterIsNeutralisedAndInnerQuotesAreDoubled() {
        assertThat(CsvWriter.cell("=HYPERLINK(\"http://x\",\"y\")"))
                .isEqualTo("\"'=HYPERLINK(\"\"http://x\"\",\"\"y\"\")\"");
        assertThat(CsvWriter.cell("+SUM(A1)")).isEqualTo("\"'+SUM(A1)\"");
        assertThat(CsvWriter.cell("@cmd")).isEqualTo("\"'@cmd\"");
        assertThat(CsvWriter.cell("\r=1")).isEqualTo("\"'\r=1\"");
        assertThat(CsvWriter.cell("\"")).isEqualTo("\"\"\"\"");
        assertThat(CsvWriter.cell("")).isEqualTo("\"\"");
        assertThat(CsvWriter.cell(null)).isEqualTo("\"\"");
    }

    @Test
    void aFormulaCharacterAfterTheFirstPlaceIsLeftAlone() {
        assertThat(CsvWriter.cell("a=1")).isEqualTo("\"a=1\"");
        assertThat(CsvWriter.cell("2026-12-08 09:05")).isEqualTo("\"2026-12-08 09:05\"");
        assertThat(CsvWriter.cell("4")).isEqualTo("\"4\"");
    }

    @Test
    void aNegativeNumberIsPrefixedWhichNoExportedNumberColumnCanHold() {
        // Documented behaviour: "-2" becomes text. The exported numeric columns (id, counts, rating 1-5) are never negative.
        assertThat(CsvWriter.cell("-2")).isEqualTo("\"'-2\"");
    }

    @Test
    void lineBreaksAndCommasInsideACellStayInsideItsQuotes() {
        byte[] bytes = CsvWriter.toBytes(List.of(List.of("a,b", "line1\r\nline2", "x\ny"), List.of("z")));
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(text).isEqualTo("\"a,b\",\"line1\r\nline2\",\"x\ny\"\r\n\"z\"\r\n");
    }

    @Test
    void nonAsciiTextIsUtf8AfterTheBom() {
        byte[] bytes = CsvWriter.toBytes(List.of(List.of("Café 日本 😀")));
        assertThat(Arrays.copyOf(bytes, 3)).containsExactly(0xEF, 0xBB, 0xBF);
        assertThat(new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8))
                .isEqualTo("\"Café 日本 😀\"\r\n");
    }

    @Test
    void anEmptyRowIsAnEmptyLineAndNoRowsIsOnlyTheBom() {
        assertThat(CsvWriter.toBytes(List.of())).containsExactly(0xEF, 0xBB, 0xBF);
        assertThat(CsvWriter.toBytes(List.of(List.of()))).containsExactly(0xEF, 0xBB, 0xBF, '\r', '\n');
    }

    @Test
    void aNullCellInsideARowIsEmpty() {
        List<String> row = new ArrayList<>();
        row.add(null);
        row.add("x");
        byte[] bytes = CsvWriter.toBytes(List.of(row));
        assertThat(new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8)).isEqualTo("\"\",\"x\"\r\n");
    }

    // ---------------------------------------------------------------- RatingSummary

    @Test
    void aMeanIsRoundedHalfUpToOneDecimal() {
        assertThat(new RatingSummary(3.55, 2).averageLabel()).isEqualTo("3.6");
        assertThat(new RatingSummary(3.65, 2).averageLabel()).isEqualTo("3.7");
        assertThat(new RatingSummary(4.0, 1).averageLabel()).isEqualTo("4.0");
        assertThat(new RatingSummary(3.6667, 3).averageLabel()).isEqualTo("3.7");
        assertThat(new RatingSummary(5.0, 1).averageLabel()).isEqualTo("5.0");
        assertThat(new RatingSummary(null, 0).averageLabel()).isEqualTo("No ratings yet");
        // A mean with a count of 0 is not shown as a number.
        assertThat(new RatingSummary(4.0, 0).averageLabel()).isEqualTo("No ratings yet");
        assertThat(new RatingSummary(null, 3).averageLabel()).isEqualTo("No ratings yet");
    }

    // ---------------------------------------------------------------- ReportServiceImpl

    private final ReportDao dao = mock(ReportDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final ReportServiceImpl service = new ReportServiceImpl(dao, audit, ReportFixtures.clock());
    private final ReportRange range = ReportFixtures.defaultRange();

    private static CountRow counted(String key, long count) {
        return new CountRow(key, key, count, null);
    }

    @Test
    void aNullSourceIsNotAssessedYetAndUnknownOrLowerCaseKeysAreDropped() {
        when(dao.sourceCounts(any(), any())).thenReturn(List.of(counted(null, 3), counted("rules", 9),
                counted("RULES", 4), counted("MODEL", 7)));
        AdminDashboard d = service.adminDashboard(ADMIN, range, "ip");
        assertThat(d.bySource()).extracting(CountRow::key).containsExactly("AI", "RULES", "ADMIN", "NOT_ASSESSED");
        assertThat(d.bySource()).extracting(CountRow::count).containsExactly(0L, 4L, 0L, 3L);
        assertThat(d.bySource()).extracting(CountRow::label).containsExactly("AI", "Rules", "Admin",
                "Not assessed yet");
    }

    @Test
    void aNullStatusOrPriorityKeyIsDroppedAndNotCountedInTheTotal() {
        when(dao.statusCounts(any(), any())).thenReturn(List.of(counted(null, 5), counted("OPEN", 2),
                counted("DELETED", 50)));
        when(dao.priorityCounts(any(), any())).thenReturn(List.of(counted(null, 5), counted("PENDING", 2)));
        AdminDashboard d = service.adminDashboard(ADMIN, range, "ip");
        assertThat(d.total()).isEqualTo(2);
        assertThat(d.byStatus()).extracting(CountRow::count).containsExactly(2L, 0L, 0L, 0L, 0L);
        assertThat(d.byPriority()).extracting(CountRow::key)
                .containsExactly("CRITICAL", "HIGH", "MEDIUM", "LOW", "PENDING");
        assertThat(d.byPriority()).extracting(CountRow::count).containsExactly(0L, 0L, 0L, 0L, 2L);
    }

    @Test
    void aKeyReturnedTwiceIsAddedUp() {
        when(dao.statusCounts(any(), any())).thenReturn(List.of(counted("OPEN", 2), counted("OPEN", 3)));
        assertThat(service.adminDashboard(ADMIN, range, "ip").byStatus().get(0).count()).isEqualTo(5);
    }

    @Test
    void theTrendHasOnePointPerDayAndIgnoresDaysOutsideTheRangeAndRepeatedDaysAreAdded() {
        LocalDate first = range.from();
        when(dao.createdPerDay(any(), any(), anyInt())).thenReturn(List.of(
                new DayCount(first.minusDays(1), 99), new DayCount(first, 1), new DayCount(TODAY, 2),
                new DayCount(TODAY, 3), new DayCount(TODAY.plusDays(1), 77)));
        when(dao.resolvedPerDay(any(), any(), anyInt())).thenReturn(List.of(new DayCount(TODAY.minusDays(3), 4)));
        List<TrendPoint> trend = service.adminDashboard(ADMIN, range, "ip").trend();
        assertThat(trend).hasSize(30);
        assertThat(trend).extracting(TrendPoint::day).isEqualTo(range.days());
        assertThat(trend.get(0).created()).isEqualTo(1);
        assertThat(trend.get(29).created()).isEqualTo(5);
        assertThat(trend.get(26).resolved()).isEqualTo(4);
        assertThat(trend.stream().mapToLong(TrendPoint::created).sum()).isEqualTo(6);
    }

    @Test
    void aNullListOrNullRatingFromTheDaoIsTreatedAsEmpty() {
        when(dao.statusCounts(any(), any())).thenReturn(null);
        when(dao.categoryCounts(any(), any(), anyInt())).thenReturn(null);
        when(dao.staff(any(), any(), anyInt())).thenReturn(null);
        when(dao.rating(any(), any())).thenReturn(null);
        AdminDashboard d = service.adminDashboard(ADMIN, range, "ip");
        assertThat(d.total()).isZero();
        assertThat(d.byCategory()).isEmpty();
        assertThat(d.staff()).isEmpty();
        assertThat(d.rating().averageLabel()).isEqualTo("No ratings yet");
    }

    @Test
    void myPerformanceUsesOnlyTheSessionIdForEveryCall() {
        SessionUser other = new SessionUser(4242, "Other", Role.TECHNICIAN);
        service.myPerformance(other, range, "ip");
        verify(dao).myStatusCounts(eq(4242L), any(), any());
        verify(dao).myResolvedPerDay(eq(4242L), any(), any(), anyInt());
        verify(dao).myRating(eq(4242L), any(), any());
        verify(dao, never()).myStatusCounts(eq(20L), any(), any());
        verify(dao, never()).statusCounts(any(), any());
        verify(dao, never()).staff(any(), any(), anyInt());
    }

    @Test
    void theTechniciansResolvedCountIsResolvedPlusClosed() {
        when(dao.myStatusCounts(anyLong(), any(), any())).thenReturn(List.of(counted("RESOLVED", 1),
                counted("CLOSED", 3), counted("OPEN", 2)));
        TechnicianPerformance p = service.myPerformance(TECH, range, "ip");
        assertThat(p.assigned()).isEqualTo(6);
        assertThat(p.resolved()).isEqualTo(4);
        assertThat(p.trend()).hasSize(30).allMatch(t -> t.created() == 0);
    }

    private static TicketExportRow ticketRow(long id) {
        return new TicketExportRow(id, LocalDateTime.of(2026, 12, 1, 9, 5), "t" + id, "Network", "Block A", "Lab",
                "OPEN", "LOW", null, "NONE", null, null, null);
    }

    @Test
    void exactly5000RowsAreExportedAndAuditedWithTheirCount() {
        List<TicketExportRow> rows = new ArrayList<>();
        for (int i = 1; i <= 5000; i++) {
            rows.add(ticketRow(i));
        }
        when(dao.ticketsForExport(any(), any(), eq(5001))).thenReturn(rows);
        CsvFile file = service.export(ADMIN, "tickets", range, "ip");
        String text = new String(file.body(), 3, file.body().length - 3, StandardCharsets.UTF_8);
        assertThat(text.split("\r\n")).hasSize(5001);
        verify(audit).log(1L, "REPORT_EXPORTED", null, null, "type=tickets from=2026-11-09 to=2026-12-08 rows=5000",
                "ip");
    }

    @Test
    void row5001IsTooManyAndNothingIsAudited() {
        List<TicketExportRow> rows = new ArrayList<>(Collections.nCopies(5001, ticketRow(1)));
        when(dao.ticketsForExport(any(), any(), anyInt())).thenReturn(rows);
        assertThatThrownBy(() -> service.export(ADMIN, "tickets", range, "ip"))
                .isInstanceOf(ExportTooLargeException.class);
        verify(audit, never()).log(anyLong(), anyString(), any(), any(), anyString(), any());
    }

    @Test
    void anEmptyRangeExportsOnlyTheHeaderAndAuditsZeroRows() {
        CsvFile file = service.export(ADMIN, "tickets", range, "ip");
        String text = new String(file.body(), 3, file.body().length - 3, StandardCharsets.UTF_8);
        assertThat(text).isEqualTo("\"id\",\"created_at\",\"title\",\"category\",\"building\",\"location\",\"status\","
                + "\"priority\",\"priority_source\",\"urgency_level\",\"assignee\",\"closed_at\",\"rating\"\r\n");
        verify(audit).log(1L, "REPORT_EXPORTED", null, null, "type=tickets from=2026-11-09 to=2026-12-08 rows=0",
                "ip");
        assertThat(file.filename()).isEqualTo("fixdesk-tickets-2026-11-09-to-2026-12-08.csv");
    }

    @Test
    void anExportedRowWithMissingValuesHasEmptyCells() {
        when(dao.ticketsForExport(any(), any(), anyInt())).thenReturn(List.of(ticketRow(7)));
        CsvFile file = service.export(ADMIN, "tickets", range, "ip");
        String text = new String(file.body(), 3, file.body().length - 3, StandardCharsets.UTF_8);
        assertThat(text.split("\r\n")[1]).isEqualTo(
                "\"7\",\"2026-12-01 09:05\",\"t7\",\"Network\",\"Block A\",\"Lab\",\"OPEN\",\"LOW\",\"\",\"NONE\",\"\",\"\",\"\"");
    }

    @Test
    void theSummaryOfAnEmptyRangeHasEveryFixedSectionAndItsDetailMatchesThePlanFormat() {
        CsvFile file = service.export(ADMIN, "summary", range, "ip");
        String text = new String(file.body(), 3, file.body().length - 3, StandardCharsets.UTF_8);
        List<String> lines = Arrays.asList(text.split("\r\n"));
        assertThat(lines.get(0)).isEqualTo("\"section\",\"label\",\"value\"");
        // 5 status + 5 priority + 0 category + 4 source + 2 rating + 1 false alarms + 2 range = 19 data lines.
        assertThat(lines).hasSize(20)
                .contains("\"Rating\",\"average\",\"none\"", "\"Rating\",\"count\",\"0\"",
                        "\"False alarms\",\"count\",\"not recorded\"", "\"Range\",\"from\",\"2026-11-09\"",
                        "\"Range\",\"to\",\"2026-12-08\"", "\"Source\",\"AI\",\"0\"");
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(1L), eq("REPORT_EXPORTED"), isNull(), isNull(), detail.capture(), eq("ip"));
        assertThat(detail.getValue()).matches("type=\\w+ from=\\d{4}-\\d{2}-\\d{2} to=\\d{4}-\\d{2}-\\d{2} rows=\\d+")
                .isEqualTo("type=summary from=2026-11-09 to=2026-12-08 rows=19");
    }

    @Test
    void theSummaryRatingIsRoundedLikeThePage() {
        when(dao.rating(any(), any())).thenReturn(new RatingSummary(3.55, 2));
        when(dao.staff(any(), any(), anyInt())).thenReturn(List.of(
                new StaffRow(2, "=cmd|' /C calc'!A0", "TECHNICIAN", true, 2, 0, 2, 3.65, 2)));
        String text = new String(service.export(ADMIN, "summary", range, "ip").body(), StandardCharsets.UTF_8);
        assertThat(text).contains("\"Rating\",\"average\",\"3.6\"")
                .contains("\"Staff average rating\",\"'=cmd|' /C calc'!A0\",\"3.7\"")
                .doesNotContain(",\"=cmd");
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(anyLong(), anyString(), any(), any(), detail.capture(), any());
        assertThat(detail.getValue()).doesNotContain("cmd");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Summary", "SUMMARY", " summary", "summary ", "pdf", "tickets;", "csv"})
    void anyTypeOtherThanTheTwoExactKeysIsRefusedBeforeTheDaoIsAsked(String type) {
        assertThatThrownBy(() -> service.export(ADMIN, type, range, "ip"))
                .isInstanceOf(InvalidExportException.class);
        verify(dao, never()).ticketsForExport(any(), any(), anyInt());
        verify(dao, never()).statusCounts(any(), any());
        verify(audit, never()).log(anyLong(), anyString(), any(), any(), anyString(), any());
    }

    @Test
    void aNullTypeOrNullRangeIsRefused() {
        assertThatThrownBy(() -> service.export(ADMIN, null, range, "ip")).isInstanceOf(InvalidExportException.class);
        assertThatThrownBy(() -> service.export(ADMIN, "summary", null, "ip"))
                .isInstanceOf(InvalidExportException.class);
    }
}
