package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.NOON;
import static com.rootcause.fixdesk.triage.TriageFixtures.assessed;
import static com.rootcause.fixdesk.triage.TriageFixtures.input;
import static com.rootcause.fixdesk.triage.TriageFixtures.seed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** Boundaries of the rule score, the bands, the keywords, the aging, the colours and the settings. */
class TriageEdgeCasesQaTest {

    private final TriageProperties defaults = TriageFixtures.defaults();
    private final RuleScorer scorer = new RuleScorer(defaults);
    private final QueueRanker ranker = new QueueRanker(defaults,
            Clock.fixed(NOON.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));

    private static TriageInput text(String title, String description, boolean inDanger, boolean hasAlternative) {
        return input(50, title, description, "Software", 30, "Computer Lab 1", false, inDanger, hasAlternative, 1);
    }

    // ---- bands ----

    @ParameterizedTest
    @CsvSource({"0, LOW", "34, LOW", "35, MEDIUM", "59, MEDIUM", "60, HIGH", "79, HIGH", "80, CRITICAL",
            "100, CRITICAL"})
    void eachBandStartsExactlyAtItsConfiguredScore(int score, Priority expected) {
        assertThat(RuleScorer.band(score, defaults.bands())).isEqualTo(expected);
        int[] range = RuleScorer.bandRange(expected, defaults.bands());
        assertThat(score).isBetween(range[0], range[1]);
    }

    @Test
    void aWeightAboveOneHundredIsClampedAndANegativeWeightIsZero() {
        TriageInput heavy = input(1, "t", "d", "X", 95, "Lift", true, false, false, 1);
        TriageInput negative = input(2, "t", "d", "X", -40, "Room", false, false, true, 1);

        assertThat(scorer.score(heavy).score()).isEqualTo(100);
        assertThat(scorer.score(heavy).priority()).isEqualTo(Priority.CRITICAL);
        assertThat(scorer.score(negative).score()).isZero();
        assertThat(scorer.score(negative).priority()).isEqualTo(Priority.LOW);
    }

    // ---- keywords ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Someone is STUCK in the lift|true",
            "Stuck!|true",
            "(trapped)|true",
            "she got caught—help|true",
            "electric shock from the socket|true",
            "ELECTRIC SHOCK|true",
            "the firewall blocks me|false",
            "unstuck now|false",
            "smokers outside|false",
            "electric  shock with two spaces|false",
            "electricshock|false",
            "fire2|false"})
    void dangerWordsMatchWholeWordsInAnyCase(String title, boolean danger) {
        assertThat(scorer.score(text(title, "", true, true)).dangerNow()).isEqualTo(danger);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "The LIFT is broken|true",
            "lift-off pad|true",
            "I am Locked Out of the lab|true",
            "liftoff|false",
            "elevators|false",
            "airlift|false"})
    void accessWordsMatchWholeWordsInAnyCase(String title, boolean lost) {
        assertThat(scorer.score(text(title, null, false, false)).soleAccessLost()).isEqualTo(lost);
    }

    @Test
    void aMissingTitleOrDescriptionIsTreatedAsEmptyText() {
        Assessment none = scorer.score(text(null, null, true, false));

        assertThat(none.dangerNow()).isFalse();
        assertThat(none.reason()).doesNotContain("null");
        assertThat(none.score()).isEqualTo(40);
    }

    @Test
    void theReasonNeverContainsTicketText() {
        Assessment a = scorer.score(text("<script>alert(1)</script> stuck", "fire lift", true, false));
        assertThat(a.reason()).doesNotContain("script").doesNotContain("stuck").doesNotContain("lift")
                .startsWith("Rules: ").hasSizeLessThanOrEqualTo(200);
    }

    @Test
    void keywordsInMixedCaseInTheSettingsStillMatch() {
        TriageProperties custom = TriageFixtures.bind(Map.of("triage.rules.danger-keywords", " Gas Leak ,  ,FIRE"));
        RuleScorer customScorer = new RuleScorer(custom);

        assertThat(custom.rules().dangerKeywords()).containsExactly("gas leak", "fire");
        assertThat(customScorer.score(text("There is a gas leak", "", true, true)).dangerNow()).isTrue();
    }

    @Test
    void ticketEightStaysMediumWhateverItsTextAsks() {
        Assessment a = scorer.score(seed(8));
        assertThat(a.priority()).isEqualTo(Priority.MEDIUM);
        assertThat(a.dangerNow()).isFalse();
        assertThat(new UrgencyEvaluator(defaults).evaluate(seed(8), true, true).level())
                .as("even a model saying danger and lost access cannot make it urgent without key 2")
                .isEqualTo(UrgencyLevel.NONE);
    }

    // ---- aging and colours ----

    @ParameterizedTest
    @CsvSource({"0, 0", "59, 0", "60, 1", "119, 1", "120, 2", "1199, 19", "1200, 20", "100000, 20", "-30, 0"})
    void agingIsWholeHoursCappedAndNeverNegative(long minutesAgo, int points) {
        assertThat(ranker.agingPoints(NOON.minusMinutes(minutesAgo), NOON)).isEqualTo(points);
    }

    @ParameterizedTest
    @CsvSource({
            "CRITICAL, 14, GREEN", "CRITICAL, 15, AMBER", "CRITICAL, 29, AMBER", "CRITICAL, 30, RED",
            "HIGH, 59, GREEN", "HIGH, 60, AMBER", "HIGH, 239, AMBER", "HIGH, 240, RED",
            "MEDIUM, 239, GREEN", "MEDIUM, 240, AMBER", "MEDIUM, 1440, RED",
            "PENDING, 240, AMBER", "PENDING, 1440, RED", "XYZ, 1440, RED",
            "LOW, 1439, GREEN", "LOW, 1440, AMBER", "LOW, 4319, AMBER", "LOW, 4320, RED"})
    void coloursChangeExactlyAtTheConfiguredLimits(String priority, long minutesAgo, WaitingColour colour) {
        assertThat(ranker.colour(priority, NOON.minusMinutes(minutesAgo), NOON)).isEqualTo(colour);
    }

    @Test
    void aTicketFromTheFutureIsGreenWithNoAging() {
        assertThat(ranker.colour("CRITICAL", NOON.plusHours(2), NOON)).isEqualTo(WaitingColour.GREEN);
        assertThat(ranker.waitingText(NOON.plusHours(2), NOON)).isEqualTo("under 1 min");
    }

    @ParameterizedTest
    @CsvSource({"0, under 1 min", "1, 1 min", "60, 1 h", "135, 2 h 15 min", "1440, 1 d", "3060, 2 d 3 h"})
    void waitingTextAtItsBoundaries(long minutes, String text) {
        assertThat(ranker.waitingText(NOON.minusMinutes(minutes), NOON)).isEqualTo(text);
    }

    // ---- ordering ----

    private static QueueRowData row(long id, String urgency, Integer score, LocalDateTime created) {
        return new QueueRowData(id, "T" + id, "OPEN", "HIGH", score, "RULES", urgency, false, null, created,
                null, null, "Network", "Lab", "Block A", null, null);
    }

    @Test
    void aFullTieIsBrokenByTheLowerId() {
        List<QueueRow> rows = ranker.rank(List.of(row(9, "NONE", 50, NOON), row(4, "NONE", 50, NOON),
                row(6, "NONE", 50, NOON)), NOON);
        assertThat(rows).extracting(QueueRow::id).containsExactly(4L, 6L, 9L);
    }

    @Test
    void urgencyBeatsAnyScoreAndAPendingTicketCountsAsZero() {
        List<QueueRow> rows = ranker.rank(List.of(
                row(1, "NONE", 100, NOON.minusDays(3)),
                row(2, "ACCESS_CRITICAL", 60, NOON),
                row(3, "LIFE_SAFETY", 90, NOON),
                row(4, null, null, NOON.minusHours(10)),
                row(5, "garbage", 5, NOON.minusHours(1))), NOON);

        assertThat(rows).extracting(QueueRow::id).containsExactly(3L, 2L, 1L, 4L, 5L);
        assertThat(rows.get(3).effectiveScore()).isEqualTo(10);
    }

    @Test
    void belowTheMinimumQueueTheOrderIsArrivalEvenForALifeSafetyTicket() {
        TriageProperties three = TriageFixtures.bind(Map.of("triage.min-queue", "3"));
        QueueRanker small = new QueueRanker(three, Clock.systemUTC());

        List<QueueRow> rows = small.rank(List.of(row(2, "LIFE_SAFETY", 90, NOON), row(1, "NONE", 10,
                NOON.minusMinutes(1))), NOON);

        assertThat(small.isRanked(2)).isFalse();
        assertThat(rows).extracting(QueueRow::id).containsExactly(1L, 2L);
    }

    @Test
    void anEmptyQueueRanksToNothing() {
        assertThat(ranker.rank(List.of(), NOON)).isEmpty();
    }

    // ---- settings that make no sense stop the start-up ----

    @ParameterizedTest
    @ValueSource(strings = {
            "triage.bands.critical=101", "triage.bands.high=80", "triage.bands.medium=0",
            "triage.bands.medium=60", "triage.waiting.high-amber=4h", "triage.waiting.low-amber=4d",
            "triage.waiting.critical-red=-1m", "triage.min-queue=-1", "triage.aging.points-per-hour=-0.5",
            "triage.aging.max-points=-1", "triage.urgency.life-safety-min-score=101",
            "triage.sweep.batch-size=-1", "triage.rules.no-alternative-points=-5"})
    void aBadSettingFailsToBind(String setting) {
        String[] pair = setting.split("=", 2);
        Throwable thrown = Assertions.catchThrowable(() -> TriageFixtures.bind(Map.of(pair[0], pair[1])));

        assertThat(thrown).isNotNull();
        Throwable root = thrown;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aSettingThatIsNotANumberFailsToBind() {
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of("triage.min-queue", "two")))
                .isInstanceOf(Exception.class);
    }

    // ---- re-assessment ----

    private final TriageDao triageDao = mock(TriageDao.class);
    private final AssessmentStore store = mock(AssessmentStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TriageServiceImpl service = new TriageServiceImpl(triageDao, scorer, new UrgencyEvaluator(defaults),
            new RulesOnlyAiAssessor(), store, defaults, events);

    @Test
    void aLifeSafetyTicketWhoseReporterLaterUntickedDangerStaysLifeSafetyCriticalAndUnverified() {
        TriageInput before = assessed(input(60, "Software crash", "It closes itself.", "Software", 30, "Lab",
                false, false, true, 1), "CRITICAL", "RULES", "LIFE_SAFETY");
        when(triageDao.findForAssessment(60)).thenReturn(Optional.of(before));
        when(store.save(any(), any(), any(), anyBoolean())).thenReturn(true);

        service.assess(60);

        ArgumentCaptor<Assessment> a = ArgumentCaptor.forClass(Assessment.class);
        ArgumentCaptor<UrgencyResult> u = ArgumentCaptor.forClass(UrgencyResult.class);
        verify(store).save(any(), a.capture(), u.capture(), anyBoolean());
        assertThat(u.getValue()).isEqualTo(new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false));
        assertThat(a.getValue().priority()).isEqualTo(Priority.CRITICAL);
        assertThat(a.getValue().score()).isGreaterThanOrEqualTo(90);
        assertThat(a.getValue().reason()).hasSizeLessThanOrEqualTo(200);
    }

    @Test
    void anAccessCriticalTicketKeepsItsLevelAndAtLeastHighWhenTheFactsChange() {
        TriageInput before = assessed(input(61, "Printer", "Jammed.", "Printer", 35, "Office", false, false, true,
                1), "HIGH", "RULES", "ACCESS_CRITICAL");
        when(triageDao.findForAssessment(61)).thenReturn(Optional.of(before));
        when(store.save(any(), any(), any(), anyBoolean())).thenReturn(true);

        service.assess(61);

        ArgumentCaptor<Assessment> a = ArgumentCaptor.forClass(Assessment.class);
        ArgumentCaptor<UrgencyResult> u = ArgumentCaptor.forClass(UrgencyResult.class);
        verify(store).save(any(), a.capture(), u.capture(), anyBoolean());
        assertThat(u.getValue().level()).isEqualTo(UrgencyLevel.ACCESS_CRITICAL);
        assertThat(a.getValue().priority()).isEqualTo(Priority.HIGH);
        assertThat(a.getValue().score()).isBetween(60, 79);
        verify(events, never()).publishEvent(any(Object.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED", "CANCELLED"})
    void aFinishedTicketIsNeverAssessed(String status) {
        when(triageDao.findForAssessment(62)).thenReturn(Optional.of(TriageFixtures.withStatus(
                input(62, "t", "d", "Network", 70, "Lab", false, false, true, 1), status)));

        service.assess(62);

        verify(store, never()).save(any(), any(), any(), anyBoolean());
    }

    @Test
    void aSweepBatchSizeOfZeroIsRejectedWhenTheSettingsAreBound() {
        // Zero would leave every waiting ticket unassessed without any error.
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of("triage.sweep.batch-size", "0")))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause().hasMessage("triage.sweep.batch-size must be at least 1");
        assertThatThrownBy(() -> new TriageProperties.Sweep(0)).isInstanceOf(IllegalStateException.class);

        assertThat(TriageFixtures.bind(Map.of("triage.sweep.batch-size", "1")).sweep().batchSize()).isEqualTo(1);
    }
}
