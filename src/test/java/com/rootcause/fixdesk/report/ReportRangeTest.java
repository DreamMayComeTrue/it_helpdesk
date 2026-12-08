package com.rootcause.fixdesk.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The date filter of the report pages: what is accepted, and that anything else gives the last 30 days. */
class ReportRangeTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final LocalDate DEFAULT_FROM = LocalDate.of(2026, 11, 9);

    private static void isTheDefaultWith(ReportRange range, String... messages) {
        assertThat(range.from()).isEqualTo(DEFAULT_FROM);
        assertThat(range.to()).isEqualTo(TODAY);
        assertThat(range.errors()).containsExactly(messages);
    }

    // ---- defaults ----

    @Test
    void withoutDatesTheRangeIsTodayAndThe29DaysBeforeIt() {
        ReportRange range = ReportRange.parse(null, null, TODAY);

        assertThat(range.from()).isEqualTo(TODAY.minusDays(29));
        assertThat(range.to()).isEqualTo(TODAY);
        assertThat(range.errors()).isEmpty();
        assertThat(range.days()).hasSize(30);
    }

    @Test
    void blankDatesAreTheDefaultToo() {
        isTheDefaultWith(ReportRange.parse("", "   ", TODAY));
    }

    @Test
    void aStartAloneRunsToToday() {
        ReportRange range = ReportRange.parse("2026-12-01", null, TODAY);

        assertThat(range.from()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(range.to()).isEqualTo(TODAY);
        assertThat(range.errors()).isEmpty();
    }

    // ---- accepted ----

    @Test
    void twoValidDatesAreUsedAsTheyAre() {
        ReportRange range = ReportRange.parse("2026-10-01", "2026-10-31", TODAY);

        assertThat(range.from()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(range.to()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(range.errors()).isEmpty();
    }

    @Test
    void oneDayIsARange() {
        ReportRange range = ReportRange.parse("2026-12-08", "2026-12-08", TODAY);

        assertThat(range.errors()).isEmpty();
        assertThat(range.days()).containsExactly(TODAY);
    }

    @Test
    void theFirstAllowedDayAndTodayAreAccepted() {
        assertThat(ReportRange.parse("2020-01-01", "2020-12-31", TODAY).errors()).isEmpty();
        assertThat(ReportRange.parse("2026-12-08", "2026-12-08", TODAY).errors()).isEmpty();
    }

    @Test
    void aSpanOf366DaysIsTheLongestAccepted() {
        ReportRange range = ReportRange.parse("2025-12-08", "2026-12-08", TODAY);

        assertThat(range.errors()).isEmpty();
        assertThat(range.days()).hasSize(366);
    }

    @Test
    void spacesAroundADateDoNotMatter() {
        ReportRange range = ReportRange.parse(" 2026-12-01 ", "2026-12-02\t", TODAY);

        assertThat(range.errors()).isEmpty();
        assertThat(range.from()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    // ---- refused: a message and the default ----

    @Test
    void aMonthThatDoesNotExistGivesAnErrorAndTheDefault() {
        isTheDefaultWith(ReportRange.parse("2026-13-01", null, TODAY), ReportRange.FROM_INVALID);
        isTheDefaultWith(ReportRange.parse(null, "2026-13-01", TODAY), ReportRange.TO_INVALID);
    }

    @Test
    void aStartBefore2020GivesAnErrorAndTheDefault() {
        isTheDefaultWith(ReportRange.parse("2019-12-31", "2020-06-30", TODAY), ReportRange.FROM_TOO_EARLY);
    }

    @Test
    void anEndTomorrowGivesAnErrorAndTheDefault() {
        isTheDefaultWith(ReportRange.parse("2026-12-01", "2026-12-09", TODAY), ReportRange.TO_IN_FUTURE);
    }

    @Test
    void aStartAfterTheEndGivesAnErrorAndTheDefault() {
        isTheDefaultWith(ReportRange.parse("2026-12-08", "2026-12-07", TODAY), ReportRange.FROM_AFTER_TO);
    }

    @Test
    void aSpanOf367DaysGivesAnErrorAndTheDefault() {
        isTheDefaultWith(ReportRange.parse("2025-12-07", "2026-12-08", TODAY), ReportRange.TOO_LONG);
    }

    @Test
    void aStartInTheFutureIsRefused() {
        // The end defaults to today, so the start is after it.
        isTheDefaultWith(ReportRange.parse("2027-01-01", null, TODAY), ReportRange.FROM_AFTER_TO);
        isTheDefaultWith(ReportRange.parse("2027-01-01", "2027-01-31", TODAY), ReportRange.TO_IN_FUTURE);
    }

    @Test
    void oneWrongDateResetsBothDates() {
        // The start is a fine date, the end is not: neither is used.
        isTheDefaultWith(ReportRange.parse("2026-10-01", "soon", TODAY), ReportRange.TO_INVALID);
    }

    @Test
    void twoWrongDatesGiveTwoMessages() {
        isTheDefaultWith(ReportRange.parse("x", "y", TODAY), ReportRange.FROM_INVALID, ReportRange.TO_INVALID);
        isTheDefaultWith(ReportRange.parse("2019-01-01", "2027-01-01", TODAY), ReportRange.FROM_TOO_EARLY,
                ReportRange.TO_IN_FUTURE, ReportRange.TOO_LONG);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-02-30",            // a day that does not exist: refused, not moved to March
            "2026-2-3",              // not the ISO form
            "08/12/2026",
            "20261208",
            "+2026-12-01",           // eleven characters
            "2026-12-01T00:00",
            "2026-12-01 OR 1=1",
            "'; DROP TABLE tickets; --",
            "<script>alert(1)</script>",
            "today",
            "-1",
            "99999999999999999999",
    })
    void textThatIsNoIsoDateIsRefusedAndNeverRepeated(String text) {
        ReportRange range = ReportRange.parse(text, null, TODAY);

        isTheDefaultWith(range, ReportRange.FROM_INVALID);
        // The message is a fixed sentence: nothing of what was typed is in it.
        assertThat(range.errors()).noneMatch(message -> message.contains(text));
    }

    @Test
    void everyMessageIsAFixedSentence() {
        assertThat(List.of(ReportRange.FROM_INVALID, ReportRange.TO_INVALID, ReportRange.FROM_TOO_EARLY,
                ReportRange.TO_IN_FUTURE, ReportRange.FROM_AFTER_TO, ReportRange.TOO_LONG))
                .doesNotHaveDuplicates()
                .allSatisfy(message -> assertThat(message).endsWith(".").doesNotContain("%").doesNotContain("{"));
    }

    // ---- what the queries get ----

    @Test
    void theQueriesRunFromTheFirstMomentOfTheStartToTheFirstMomentAfterTheEnd() {
        ReportRange range = ReportRange.parse("2026-12-01", "2026-12-08", TODAY);

        assertThat(range.start()).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0));
        // Excluded: a ticket of 8 December 23:59:59 is inside, one of 9 December 00:00 is not.
        assertThat(range.endExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 9, 0, 0));
    }

    @Test
    void theDaysAreEveryDayOfTheRangeInOrder() {
        ReportRange range = ReportRange.parse("2026-11-29", "2026-12-02", TODAY);

        assertThat(range.days()).containsExactly(LocalDate.of(2026, 11, 29), LocalDate.of(2026, 11, 30),
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2));
    }

    @Test
    void aLeapDayIsADayOfTheRange() {
        ReportRange range = ReportRange.parse("2024-02-28", "2024-03-01", TODAY);

        assertThat(range.errors()).isEmpty();
        assertThat(range.days()).contains(LocalDate.of(2024, 2, 29)).hasSize(3);
    }

    // ---- a range built by hand is held to the same bounds ----

    @Test
    void aRangeCannotBeBuiltBackwardsTooLongOrWithoutADate() {
        assertThatThrownBy(() -> new ReportRange(TODAY, TODAY.minusDays(1), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReportRange(TODAY.minusDays(366), TODAY, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReportRange(null, TODAY, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReportRange(TODAY, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new ReportRange(TODAY.minusDays(365), TODAY, null).errors()).isEmpty();
    }

    @Test
    void theErrorsCannotBeChangedAfterwards() {
        ReportRange range = ReportRange.parse("x", null, TODAY);

        assertThatThrownBy(() -> range.errors().add("more")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> range.days().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
