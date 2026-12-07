package com.rootcause.fixdesk.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.rootcause.fixdesk.FixDeskApplication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** The triage.* settings: their defaults, their names in a properties file and their limits. */
class TriagePropertiesTest {

    private static final Path EXAMPLE = Path.of("src", "main", "resources", "application.properties.example");

    // ---- defaults ----

    @Test
    void withoutAnySettingEveryValueHasItsDefault() {
        TriageProperties properties = TriageFixtures.defaults();

        assertThat(properties.minQueue()).isEqualTo(2);
        assertThat(properties.aging()).isEqualTo(new TriageProperties.Aging(1, 20));
        assertThat(properties.bands()).isEqualTo(new TriageProperties.Bands(80, 60, 35));
        assertThat(properties.waiting()).isEqualTo(new TriageProperties.Waiting(
                Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofHours(4),
                Duration.ofHours(4), Duration.ofDays(1), Duration.ofDays(1), Duration.ofDays(3)));
        assertThat(properties.rules().criticalLocationPoints()).isEqualTo(10);
        assertThat(properties.rules().noAlternativePoints()).isEqualTo(10);
        assertThat(properties.rules().dangerKeywords()).containsExactly("trapped", "stuck", "caught", "fire",
                "smoke", "injured", "bleeding", "unconscious", "electric shock");
        assertThat(properties.rules().accessKeywords()).containsExactly("lift", "elevator", "only access",
                "wheelchair", "locked out", "cannot enter");
        assertThat(properties.urgency()).isEqualTo(new TriageProperties.Urgency(3, 90));
        assertThat(properties.sweep().batchSize()).isEqualTo(20);
        assertThat(properties.prompt()).isEqualTo(new TriageProperties.Prompt(30, 2000));
    }

    @Test
    void theSettingsAreReadFromTheirNamesInThePropertiesFile() {
        TriageProperties properties = TriageFixtures.bind(Map.ofEntries(
                Map.entry("triage.min-queue", "5"),
                Map.entry("triage.aging.points-per-hour", "0.5"),
                Map.entry("triage.aging.max-points", "10"),
                Map.entry("triage.bands.critical", "90"),
                Map.entry("triage.bands.high", "70"),
                Map.entry("triage.bands.medium", "40"),
                Map.entry("triage.waiting.critical-amber", "5m"),
                Map.entry("triage.waiting.critical-red", "10m"),
                Map.entry("triage.waiting.low-amber", "2d"),
                Map.entry("triage.waiting.low-red", "5d"),
                Map.entry("triage.rules.critical-location-points", "15"),
                Map.entry("triage.rules.no-alternative-points", "5"),
                Map.entry("triage.rules.danger-keywords", "Fire, trapped ,,"),
                Map.entry("triage.rules.access-keywords", "stairs blocked"),
                Map.entry("triage.urgency.cluster-min-reports", "4"),
                Map.entry("triage.urgency.life-safety-min-score", "95"),
                Map.entry("triage.sweep.batch-size", "7"),
                Map.entry("triage.prompt.max-open-tickets", "12"),
                Map.entry("triage.prompt.description-max-chars", "500")));

        assertThat(properties.minQueue()).isEqualTo(5);
        assertThat(properties.aging()).isEqualTo(new TriageProperties.Aging(0.5, 10));
        assertThat(properties.bands()).isEqualTo(new TriageProperties.Bands(90, 70, 40));
        assertThat(properties.waiting().criticalAmber()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.waiting().criticalRed()).isEqualTo(Duration.ofMinutes(10));
        assertThat(properties.waiting().lowAmber()).isEqualTo(Duration.ofDays(2));
        assertThat(properties.waiting().lowRed()).isEqualTo(Duration.ofDays(5));
        // Untouched pairs keep their defaults.
        assertThat(properties.waiting().highAmber()).isEqualTo(Duration.ofHours(1));
        assertThat(properties.rules().criticalLocationPoints()).isEqualTo(15);
        assertThat(properties.rules().noAlternativePoints()).isEqualTo(5);
        // Keywords are matched in lower case; spaces around them and empty entries are dropped.
        assertThat(properties.rules().dangerKeywords()).containsExactly("fire", "trapped");
        assertThat(properties.rules().accessKeywords()).containsExactly("stairs blocked");
        assertThat(properties.urgency()).isEqualTo(new TriageProperties.Urgency(4, 95));
        assertThat(properties.sweep().batchSize()).isEqualTo(7);
        assertThat(properties.prompt()).isEqualTo(new TriageProperties.Prompt(12, 500));
    }

    @Test
    void theTwoSweepTimersAreNotPartOfTheRecordAndDoNotStopTheBinding() {
        // They are placeholders of the @Scheduled annotation; an unknown key is simply left alone here.
        TriageProperties properties = TriageFixtures.bind(Map.of("triage.sweep.delay-ms", "5000",
                "triage.sweep.initial-delay-ms", "1000", "triage.sweep.batch-size", "3"));

        assertThat(properties.sweep()).isEqualTo(new TriageProperties.Sweep(3));
    }

    // ---- limits ----

    @ParameterizedTest
    @CsvSource({
            "101, 60, 35",
            "80, 80, 35",
            "80, 85, 35",
            "80, 60, 60",
            "80, 60, 70",
            "80, 60, 0",
            "80, 60, -5"})
    void bandsThatAreNotInDescendingOrderInsideZeroToAHundredStopTheStart(int critical, int high, int medium) {
        assertThatThrownBy(() -> new TriageProperties.Bands(critical, high, medium))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("triage.bands");
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of("triage.bands.critical", String.valueOf(critical),
                "triage.bands.high", String.valueOf(high), "triage.bands.medium", String.valueOf(medium))))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void bandsAtTheirOuterLimitsAreAccepted() {
        assertThat(new TriageProperties.Bands(100, 2, 1).critical()).isEqualTo(100);
    }

    @ParameterizedTest
    @ValueSource(strings = {"critical", "high", "medium", "low"})
    void anAmberLimitThatIsNotShorterThanItsRedLimitStopsTheStart(String priority) {
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of("triage.waiting." + priority + "-amber", "10d",
                "triage.waiting." + priority + "-red", "10d")))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause().hasMessageContaining("triage.waiting." + priority + "-amber");
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of("triage.waiting." + priority + "-amber", "11d",
                "triage.waiting." + priority + "-red", "10d")))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void aNegativeDurationStopsTheStart() {
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of("triage.waiting.high-amber", "-1h")))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"triage.min-queue", "triage.aging.points-per-hour", "triage.aging.max-points",
            "triage.rules.critical-location-points", "triage.rules.no-alternative-points",
            "triage.urgency.cluster-min-reports", "triage.urgency.life-safety-min-score",
            "triage.sweep.batch-size", "triage.prompt.max-open-tickets", "triage.prompt.description-max-chars"})
    void aNegativeNumberStopsTheStart(String key) {
        assertThatThrownBy(() -> TriageFixtures.bind(Map.of(key, "-1")))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause().hasMessageContaining(key);
    }

    @Test
    void aLifeSafetyScoreAboveAHundredStopsTheStart() {
        assertThatThrownBy(() -> new TriageProperties.Urgency(3, 101)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void zeroIsAllowedWhereItOnlySwitchesSomethingOff() {
        TriageProperties properties = TriageFixtures.bind(Map.of("triage.min-queue", "0",
                "triage.aging.points-per-hour", "0", "triage.aging.max-points", "0",
                "triage.rules.danger-keywords", ""));

        assertThat(properties.minQueue()).isZero();
        assertThat(properties.aging().maxPoints()).isZero();
        assertThat(properties.rules().dangerKeywords()).isEmpty();
    }

    // ---- where the settings come from ----

    @Test
    void theClassIsFoundByThePropertiesScanOfTheApplication() {
        assertThat(TriageProperties.class.getAnnotation(ConfigurationProperties.class).prefix()).isEqualTo("triage");
        assertThat(FixDeskApplication.class.isAnnotationPresent(ConfigurationPropertiesScan.class)).isTrue();
    }

    @Test
    void theExampleFileNamesEveryKeyWithItsDefault() throws IOException {
        List<String> lines = Files.readAllLines(EXAMPLE, StandardCharsets.UTF_8);

        assertThat(lines).contains(
                "triage.min-queue=2",
                "triage.aging.points-per-hour=1",
                "triage.aging.max-points=20",
                "triage.bands.critical=80",
                "triage.bands.high=60",
                "triage.bands.medium=35",
                "triage.waiting.critical-amber=15m",
                "triage.waiting.critical-red=30m",
                "triage.waiting.high-amber=1h",
                "triage.waiting.high-red=4h",
                "triage.waiting.medium-amber=4h",
                "triage.waiting.medium-red=1d",
                "triage.waiting.low-amber=1d",
                "triage.waiting.low-red=3d",
                "triage.rules.critical-location-points=10",
                "triage.rules.no-alternative-points=10",
                "triage.rules.danger-keywords=trapped,stuck,caught,fire,smoke,injured,bleeding,unconscious,"
                        + "electric shock",
                "triage.rules.access-keywords=lift,elevator,only access,wheelchair,locked out,cannot enter",
                "triage.urgency.cluster-min-reports=3",
                "triage.urgency.life-safety-min-score=90",
                "triage.sweep.batch-size=20",
                "triage.sweep.delay-ms=60000",
                "triage.sweep.initial-delay-ms=20000",
                "triage.prompt.max-open-tickets=30",
                "triage.prompt.description-max-chars=2000");
    }

    @Test
    void theExampleFileBindsToTheSameValuesAsTheDefaultsInCode() throws IOException {
        Properties example = new Properties();
        try (var reader = Files.newBufferedReader(EXAMPLE, StandardCharsets.UTF_8)) {
            example.load(reader);
        }
        Map<String, String> triage = new HashMap<>();
        example.stringPropertyNames().stream().filter(key -> key.startsWith("triage."))
                .forEach(key -> triage.put(key, example.getProperty(key)));

        assertThat(triage).hasSize(25);
        assertThat(TriageFixtures.bind(triage)).isEqualTo(TriageFixtures.defaults());
    }
}
