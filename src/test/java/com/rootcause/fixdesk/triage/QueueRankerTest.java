package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.NOON;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The order of the queue, the aging points, the colours and the waiting text, with a fixed clock (AC-33). */
class QueueRankerTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");
    private static final Clock FIXED = Clock.fixed(NOON.atZone(ZONE).toInstant(), ZONE);

    private final QueueRanker ranker = new QueueRanker(TriageFixtures.defaults(), FIXED);

    private static QueueRanker rankerWith(Map<String, String> settings) {
        return new QueueRanker(TriageFixtures.bind(settings), FIXED);
    }

    /** A waiting ticket that was reported so many minutes before noon. */
    private static QueueRowData row(long id, String priority, Integer score, String urgency, long minutesAgo) {
        return row(id, priority, score, urgency, null, minutesAgo);
    }

    private static QueueRowData row(long id, String priority, Integer score, String urgency, Boolean dangerNow,
                                    long minutesAgo) {
        return new QueueRowData(id, "Ticket " + id, "OPEN", priority, score,
                "PENDING".equals(priority) ? null : "RULES", urgency, "LIFE_SAFETY".equals(urgency), dangerNow,
                NOON.minusMinutes(minutesAgo), null, null, "Network", "Computer Lab 2", "Block A", null,
                "PENDING".equals(priority) ? null : "Rules: category weight 70");
    }

    private static List<Long> ids(List<QueueRow> rows) {
        return rows.stream().map(QueueRow::id).toList();
    }

    // ---- the clock ----

    @Test
    void nowIsReadFromTheSharedClock() {
        assertThat(ranker.now()).isEqualTo(NOON);
    }

    // ---- aging ----

    @ParameterizedTest
    @CsvSource({
            "0, 0", "59, 0", "60, 1", "119, 1", "120, 2", "600, 10", "1200, 20", "1201, 20", "100000, 20"})
    void agingIsOnePointForEachFullHourUpToTheCap(long minutesAgo, int expected) {
        assertThat(ranker.agingPoints(NOON.minusMinutes(minutesAgo), NOON)).isEqualTo(expected);
    }

    @Test
    void agingFollowsThePointsPerHourAndTheCapOfTheSettings() {
        QueueRanker half = rankerWith(Map.of("triage.aging.points-per-hour", "0.5"));
        QueueRanker fast = rankerWith(Map.of("triage.aging.points-per-hour", "3", "triage.aging.max-points", "7"));

        assertThat(half.agingPoints(NOON.minusHours(3), NOON)).as("floor of 1.5").isEqualTo(1);
        assertThat(half.agingPoints(NOON.minusHours(4), NOON)).isEqualTo(2);
        assertThat(fast.agingPoints(NOON.minusHours(2), NOON)).isEqualTo(6);
        assertThat(fast.agingPoints(NOON.minusHours(3), NOON)).as("capped").isEqualTo(7);
    }

    @Test
    void aTicketFromTheFutureEarnsNoPointsAndIsNeverNegative() {
        assertThat(ranker.agingPoints(NOON.plusHours(5), NOON)).isZero();
        assertThat(ranker.waitingText(NOON.plusHours(5), NOON)).isEqualTo("under 1 min");
    }

    // ---- the effective score ----

    @Test
    void theEffectiveScoreIsTheStoredScorePlusTheAgingPointsCountedOnce() {
        List<QueueRow> rows = ranker.rank(List.of(row(1, "HIGH", 70, "NONE", 180), row(2, "LOW", 30, "NONE", 5)),
                NOON);

        QueueRow first = rows.get(0);
        assertThat(first.id()).isEqualTo(1);
        assertThat(first.agingPoints()).isEqualTo(3);
        assertThat(first.effectiveScore()).isEqualTo(73);
        assertThat(rows.get(1).agingPoints()).isZero();
        assertThat(rows.get(1).effectiveScore()).isEqualTo(30);
    }

    @Test
    void aTicketThatIsStillBeingAssessedCountsAsZeroPlusItsAging() {
        List<QueueRow> rows = ranker.rank(List.of(row(1, "PENDING", null, "NONE", 300),
                row(2, "LOW", 2, "NONE", 0)), NOON);

        assertThat(ids(rows)).containsExactly(1L, 2L);
        assertThat(rows.get(0).effectiveScore()).isEqualTo(5);
    }

    // ---- the order ----

    @Test
    void theOrderIsUrgencyThenEffectiveScoreThenAgeThenId() {
        List<QueueRowData> rows = List.of(
                row(1, "HIGH", 70, "NONE", 30),
                row(2, "CRITICAL", 85, "ACCESS_CRITICAL", 20),
                row(3, "CRITICAL", 90, "LIFE_SAFETY", 3),
                row(4, "CRITICAL", 95, "NONE", 1),
                row(5, "HIGH", 70, "NONE", 40),
                row(6, "HIGH", 70, "NONE", 40),
                row(7, "LOW", 30, "NONE", 2880));

        List<QueueRow> ranked = ranker.rank(rows, NOON);

        // Life safety, access critical, then scores 95, 70 (older first, lower id first), and 30 + 20 aging.
        assertThat(ids(ranked)).containsExactly(3L, 2L, 4L, 5L, 6L, 1L, 7L);
        assertThat(ranker.isRanked(rows.size())).isTrue();
    }

    @Test
    void urgencyBeatsAnyScore() {
        List<QueueRow> ranked = ranker.rank(List.of(row(1, "CRITICAL", 100, "NONE", 6000),
                row(2, "HIGH", 60, "ACCESS_CRITICAL", 0)), NOON);

        assertThat(ids(ranked)).containsExactly(2L, 1L);
    }

    @Test
    void agingCanLiftAnOlderTicketAboveANewerOneWithAHigherStoredScore() {
        List<QueueRow> ranked = ranker.rank(List.of(row(1, "HIGH", 62, "NONE", 0),
                row(2, "MEDIUM", 55, "NONE", 600)), NOON);

        assertThat(ids(ranked)).containsExactly(2L, 1L);
        assertThat(ranked.get(0).effectiveScore()).isEqualTo(65);
    }

    @Test
    void withFewerTicketsThanTheMinimumTheQueueIsInArrivalOrderAndNotRanked() {
        List<QueueRowData> one = List.of(row(1, "LOW", 10, "NONE", 5));

        assertThat(ids(ranker.rank(one, NOON))).containsExactly(1L);
        assertThat(ranker.isRanked(1)).isFalse();
        assertThat(ranker.isRanked(0)).isFalse();
        assertThat(ranker.isRanked(2)).isTrue();
    }

    @Test
    void belowTheMinimumEvenAnUrgentTicketKeepsItsPlaceInArrivalOrder() {
        QueueRanker five = rankerWith(Map.of("triage.min-queue", "5"));
        List<QueueRowData> rows = List.of(row(3, "CRITICAL", 90, "LIFE_SAFETY", 1), row(1, "LOW", 10, "NONE", 50),
                row(2, "HIGH", 70, "NONE", 50));

        assertThat(ids(five.rank(rows, NOON))).containsExactly(1L, 2L, 3L);
        assertThat(five.isRanked(rows.size())).isFalse();
    }

    @Test
    void anEmptyQueueStaysEmpty() {
        assertThat(ranker.rank(List.of(), NOON)).isEmpty();
    }

    // ---- colours ----

    @ParameterizedTest
    @CsvSource({
            "CRITICAL, 14, GREEN", "CRITICAL, 15, AMBER", "CRITICAL, 29, AMBER", "CRITICAL, 30, RED",
            "HIGH, 59, GREEN", "HIGH, 60, AMBER", "HIGH, 239, AMBER", "HIGH, 240, RED",
            "MEDIUM, 239, GREEN", "MEDIUM, 240, AMBER", "MEDIUM, 1439, AMBER", "MEDIUM, 1440, RED",
            "LOW, 1439, GREEN", "LOW, 1440, AMBER", "LOW, 4319, AMBER", "LOW, 4320, RED",
            "PENDING, 239, GREEN", "PENDING, 240, AMBER", "PENDING, 1440, RED"})
    void theColourFollowsTheLimitsOfThePriorityAndPendingUsesMedium(String priority, long minutesAgo,
                                                                    WaitingColour expected) {
        assertThat(ranker.colour(priority, NOON.minusMinutes(minutesAgo), NOON)).isEqualTo(expected);
    }

    @Test
    void anUnknownPriorityUsesTheMediumLimitsToo() {
        assertThat(ranker.colour(null, NOON.minusHours(5), NOON)).isEqualTo(WaitingColour.AMBER);
        assertThat(ranker.colour("URGENT", NOON.minusHours(5), NOON)).isEqualTo(WaitingColour.AMBER);
    }

    @Test
    void theLimitsComeFromTheSettings() {
        QueueRanker tuned = rankerWith(Map.of("triage.waiting.high-amber", "10m", "triage.waiting.high-red", "20m"));

        assertThat(tuned.colour("HIGH", NOON.minusMinutes(9), NOON)).isEqualTo(WaitingColour.GREEN);
        assertThat(tuned.colour("HIGH", NOON.minusMinutes(10), NOON)).isEqualTo(WaitingColour.AMBER);
        assertThat(tuned.colour("HIGH", NOON.minusMinutes(20), NOON)).isEqualTo(WaitingColour.RED);
    }

    @Test
    void eachRowCarriesItsColourAndEveryColourHasAWord() {
        List<QueueRow> rows = ranker.rank(List.of(row(1, "CRITICAL", 90, "NONE", 45), row(2, "LOW", 10, "NONE", 45)),
                NOON);

        assertThat(rows.get(0).colour()).isEqualTo(WaitingColour.RED);
        assertThat(rows.get(1).colour()).isEqualTo(WaitingColour.GREEN);
        assertThat(WaitingColour.RED.label()).isEqualTo("Red");
        assertThat(WaitingColour.AMBER.label()).isEqualTo("Amber");
        assertThat(WaitingColour.GREEN.label()).isEqualTo("Green");
    }

    // ---- waiting text ----

    @ParameterizedTest
    @CsvSource({
            "0, under 1 min", "1, 1 min", "59, 59 min", "60, 1 h", "135, 2 h 15 min", "1439, 23 h 59 min",
            "1440, 1 d", "3060, 2 d 3 h", "4320, 3 d", "4379, 3 d"})
    void theWaitingTimeIsWrittenInWords(long minutesAgo, String expected) {
        assertThat(ranker.waitingText(NOON.minusMinutes(minutesAgo), NOON)).isEqualTo(expected);
    }

    // ---- unverified ----

    @Test
    void aLifeSafetyTicketIsUnverifiedUnlessDangerNowIsTrue() {
        List<QueueRow> rows = ranker.rank(List.of(
                row(1, "CRITICAL", 90, "LIFE_SAFETY", Boolean.TRUE, 4),
                row(2, "CRITICAL", 90, "LIFE_SAFETY", Boolean.FALSE, 3),
                row(3, "CRITICAL", 90, "LIFE_SAFETY", null, 2),
                row(4, "CRITICAL", 85, "ACCESS_CRITICAL", Boolean.FALSE, 1),
                row(5, "LOW", 10, "NONE", null, 0)), NOON);

        assertThat(rows).extracting(QueueRow::id).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(rows).extracting(QueueRow::unverified).containsExactly(false, true, true, false, false);
    }

    @Test
    void theStartButtonIsLeftToTheServiceAndCanBeSwitchedOnPerRow() {
        QueueRow row = ranker.rank(List.of(row(1, "LOW", 10, "NONE", 5)), NOON).get(0);

        assertThat(row.canStart()).isFalse();
        QueueRow startable = row.withCanStart(true);
        assertThat(startable.canStart()).isTrue();
        assertThat(startable.ticket()).isSameAs(row.ticket());
        assertThat(startable.effectiveScore()).isEqualTo(row.effectiveScore());
    }

    // ---- the score a page shows ----

    @Test
    void theShownScoreStopsAtOneHundredButTheOrderStillUsesTheFullEffectiveScore() {
        // 95 + 12 = 107 and 98 + 5 = 103: both are shown as 100, and the first still ranks higher.
        List<QueueRow> ranked = ranker.rank(List.of(row(1, "CRITICAL", 98, "NONE", 300),
                row(2, "CRITICAL", 95, "NONE", 720), row(3, "HIGH", 70, "NONE", 180)), NOON);

        assertThat(ids(ranked)).containsExactly(2L, 1L, 3L);
        assertThat(ranked).extracting(QueueRow::effectiveScore).containsExactly(107, 103, 73);
        assertThat(ranked).extracting(QueueRow::shownScore).containsExactly(100, 100, 73);
        assertThat(ranked).extracting(QueueRow::agingPoints).containsExactly(12, 5, 3);
    }

    @Test
    void theStoredScoreLeavesTheAgingOutIsZeroWhileBeingAssessedAndStopsAtOneHundredToo() {
        List<QueueRow> rows = ranker.rank(List.of(row(1, "CRITICAL", 90, "NONE", 1020),
                row(2, "PENDING", null, "NONE", 600), row(3, "CRITICAL", 140, "NONE", 0)), NOON);
        QueueRow aged = rows.stream().filter(row -> row.id() == 1).findFirst().orElseThrow();
        QueueRow pending = rows.stream().filter(row -> row.id() == 2).findFirst().orElseThrow();
        QueueRow overTheTop = rows.stream().filter(row -> row.id() == 3).findFirst().orElseThrow();

        // The numbers of the queue page: 90 stored and 17 hours of waiting.
        assertThat(aged.effectiveScore()).isEqualTo(107);
        assertThat(aged.storedScore()).isEqualTo(90);
        assertThat(aged.shownScore()).isEqualTo(100);
        assertThat(pending.effectiveScore()).isEqualTo(10);
        assertThat(pending.storedScore()).isZero();
        assertThat(pending.shownScore()).isEqualTo(10);
        assertThat(overTheTop.storedScore()).isEqualTo(QueueRow.MAX_SHOWN_SCORE);
        assertThat(overTheTop.shownScore()).isEqualTo(100);
    }

    @Test
    void switchingTheStartButtonOnKeepsBothShownScores() {
        QueueRow row = ranker.rank(List.of(row(1, "CRITICAL", 95, "NONE", 720)), NOON).get(0).withCanStart(true);

        assertThat(row.shownScore()).isEqualTo(100);
        assertThat(row.storedScore()).isEqualTo(95);
    }

    @Test
    void theInputListIsNotChanged() {
        List<QueueRowData> rows = new java.util.ArrayList<>(List.of(row(1, "LOW", 10, "NONE", 5),
                row(2, "CRITICAL", 90, "NONE", 1)));

        ranker.rank(rows, LocalDateTime.of(2026, 12, 7, 12, 0));

        assertThat(rows).extracting(QueueRowData::id).containsExactly(1L, 2L);
    }
}
