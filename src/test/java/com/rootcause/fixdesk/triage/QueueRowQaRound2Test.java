package com.rootcause.fixdesk.triage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Second review round: the score a queue row shows, at the boundaries of the cap. */
class QueueRowQaRound2Test {

    private static QueueRow row(Integer stored, int effective, int aging) {
        QueueRowData data = new QueueRowData(5, "Printer jam", "OPEN", stored == null ? "PENDING" : "HIGH", stored,
                stored == null ? null : "RULES", "NONE", false, null, LocalDateTime.of(2026, 12, 1, 9, 0), null, null,
                "Printer", "Office", "Block A", null, null);
        return new QueueRow(data, effective, aging, WaitingColour.GREEN, "5 min", false, false);
    }

    @ParameterizedTest
    @CsvSource({"0, 0", "1, 1", "99, 99", "100, 100", "101, 100", "250, 100"})
    void theWaitingScoreIsShownCappedAtOneHundred(int effective, int shown) {
        assertThat(row(50, effective, 0).shownScore()).isEqualTo(shown);
        // The order still uses the full value.
        assertThat(row(50, effective, 0).effectiveScore()).isEqualTo(effective);
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL, 0", "0, 0", "99, 99", "100, 100", "101, 100"}, nullValues = "NULL")
    void theStoredScoreIsShownCappedAndNeverIncludesAging(Integer stored, int shown) {
        assertThat(row(stored, 140, 40).storedScore()).isEqualTo(shown);
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void decidingTheStartButtonKeepsTheScores(boolean allowed) {
        QueueRow original = row(100, 117, 17);
        QueueRow decided = original.withCanStart(allowed);

        assertThat(decided.canStart()).isEqualTo(allowed);
        assertThat(decided.shownScore()).isEqualTo(100);
        assertThat(decided.effectiveScore()).isEqualTo(117);
        assertThat(decided.agingPoints()).isEqualTo(17);
    }
}
