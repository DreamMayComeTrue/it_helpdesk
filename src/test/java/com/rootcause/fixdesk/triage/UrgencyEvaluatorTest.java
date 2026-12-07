package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.input;
import static com.rootcause.fixdesk.triage.TriageFixtures.seed;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The two-key rule: the level for every mix of the two keys, and the demo tickets. */
class UrgencyEvaluatorTest {

    private final TriageProperties properties = TriageFixtures.defaults();
    private final RuleScorer scorer = new RuleScorer(properties);
    private final UrgencyEvaluator evaluator = new UrgencyEvaluator(properties);

    private static TriageInput ticket(boolean inDanger, boolean hasAlternative, boolean critical, int active) {
        return input(50, "Something is broken", "It does not work.", "Lab PC", 50, "Computer Lab 1", critical,
                inDanger, hasAlternative, active);
    }

    private UrgencyResult byRules(TriageInput in) {
        Assessment rules = scorer.score(in);
        return evaluator.evaluate(in, rules.dangerNow(), rules.soleAccessLost());
    }

    // ---- the demo tickets (AC-27) ----

    @ParameterizedTest
    @CsvSource({
            "1, NONE", "2, NONE", "3, NONE", "4, NONE", "5, NONE", "6, ACCESS_CRITICAL", "7, LIFE_SAFETY",
            "8, NONE"})
    void theDemoTicketsGetTheUrgencyOfThePlan(int ticket, UrgencyLevel expected) {
        assertThat(byRules(seed(ticket)).level()).isEqualTo(expected);
    }

    @Test
    void theEscalatorTicketIsVerifiedLifeSafetyAndTheLiftTicketIsAccessCritical() {
        assertThat(byRules(seed(7))).isEqualTo(new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true));
        assertThat(byRules(seed(6))).isEqualTo(new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true));
    }

    @Test
    void threeReportsAtOneLocationAreNotUrgentWhileAnotherWayExists() {
        // Tickets 3 to 5: the cluster is key 2, but key 1 is missing because an alternative exists.
        TriageInput wifi = seed(3);
        assertThat(wifi.activeReportsAtLocation()).isEqualTo(3);

        assertThat(byRules(wifi)).isEqualTo(UrgencyResult.NONE);
    }

    @Test
    void theTicketThatAsksToBeMarkedCriticalIsNotUrgentWhateverKeyOneSays() {
        TriageInput printer = seed(8);

        assertThat(evaluator.evaluate(printer, true, false)).isEqualTo(UrgencyResult.NONE);
        assertThat(evaluator.evaluate(printer, false, false)).isEqualTo(UrgencyResult.NONE);
    }

    // ---- life safety (AC-28) ----

    @Test
    void theReportersAnswerAloneIsLifeSafetyMarkedUnverified() {
        TriageInput in = ticket(true, true, false, 1);

        assertThat(evaluator.evaluate(in, false, false)).isEqualTo(new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false));
    }

    @Test
    void theReportersAnswerWithDangerNowIsVerifiedLifeSafety() {
        TriageInput in = ticket(true, true, false, 1);

        assertThat(evaluator.evaluate(in, true, false)).isEqualTo(new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true));
    }

    @Test
    void dangerNowWithoutTheReportersAnswerIsNotUrgent() {
        // Key 1 alone, from keywords or from a model: never enough.
        TriageInput in = ticket(false, true, false, 1);

        assertThat(evaluator.evaluate(in, true, false)).isEqualTo(UrgencyResult.NONE);
    }

    @Test
    void lifeSafetyIsCheckedBeforeAccessCritical() {
        TriageInput in = ticket(true, false, true, 5);

        assertThat(evaluator.evaluate(in, false, true).level()).isEqualTo(UrgencyLevel.LIFE_SAFETY);
    }

    // ---- access critical (AC-29) ----

    @ParameterizedTest
    @CsvSource({
            // soleAccessLost, critical, hasAlternative, activeReports, expected
            "true,  true,  true,  1, ACCESS_CRITICAL",
            "true,  false, false, 1, ACCESS_CRITICAL",
            "true,  false, true,  3, ACCESS_CRITICAL",
            "true,  false, true,  2, NONE",
            "true,  false, true,  1, NONE",
            "false, true,  false, 1, ACCESS_CRITICAL",
            "false, true,  true,  1, NONE",
            "false, false, false, 1, NONE",
            "false, false, true,  9, NONE"})
    void accessCriticalNeedsBothKeysOrACriticalLocationWithNoOtherWay(
            boolean soleAccessLost, boolean critical, boolean hasAlternative, int active, UrgencyLevel expected) {
        TriageInput in = ticket(false, hasAlternative, critical, active);

        UrgencyResult result = evaluator.evaluate(in, false, soleAccessLost);

        assertThat(result.level()).isEqualTo(expected);
        assertThat(result.verified()).isEqualTo(expected == UrgencyLevel.ACCESS_CRITICAL);
    }

    @Test
    void aCriticalLocationWithNoOtherWayIsAccessCriticalEvenWhenKeyOneSaysNo() {
        // What a model that is down, or that answers sole_access_lost=false, leaves behind.
        TriageInput in = ticket(false, false, true, 1);

        assertThat(evaluator.evaluate(in, false, false)).isEqualTo(new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true));
    }

    @Test
    void theClusterSizeComesFromTheSettings() {
        UrgencyEvaluator tuned = new UrgencyEvaluator(
                TriageFixtures.bind(Map.of("triage.urgency.cluster-min-reports", "5")));
        TriageInput four = ticket(false, true, false, 4);
        TriageInput five = ticket(false, true, false, 5);

        assertThat(tuned.evaluate(four, false, true).level()).isEqualTo(UrgencyLevel.NONE);
        assertThat(tuned.evaluate(five, false, true).level()).isEqualTo(UrgencyLevel.ACCESS_CRITICAL);
    }

    // ---- the enum ----

    @Test
    void theLevelsRankFromNoneToLifeSafetyAndUnknownValuesCountAsNone() {
        assertThat(UrgencyLevel.NONE.rank()).isZero();
        assertThat(UrgencyLevel.ACCESS_CRITICAL.rank()).isEqualTo(1);
        assertThat(UrgencyLevel.LIFE_SAFETY.rank()).isEqualTo(2);
        assertThat(UrgencyLevel.of("LIFE_SAFETY")).isEqualTo(UrgencyLevel.LIFE_SAFETY);
        assertThat(UrgencyLevel.of(null)).isEqualTo(UrgencyLevel.NONE);
        assertThat(UrgencyLevel.of("life_safety")).isEqualTo(UrgencyLevel.NONE);
        assertThat(UrgencyLevel.max(UrgencyLevel.ACCESS_CRITICAL, UrgencyLevel.NONE))
                .isEqualTo(UrgencyLevel.ACCESS_CRITICAL);
        assertThat(UrgencyLevel.max(UrgencyLevel.ACCESS_CRITICAL, UrgencyLevel.LIFE_SAFETY))
                .isEqualTo(UrgencyLevel.LIFE_SAFETY);
    }
}
