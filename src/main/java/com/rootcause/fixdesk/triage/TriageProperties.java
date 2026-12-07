package com.rootcause.fixdesk.triage;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code triage.*}: how a ticket is scored, when it is urgent and
 * how the queue is ordered and coloured. The values are initial ones, tuned in
 * application.properties and never hard-coded in the code that uses them. A value
 * that makes no sense stops the application at start-up.
 *
 * <p>Two keys are not here: {@code triage.sweep.delay-ms} and
 * {@code triage.sweep.initial-delay-ms} are read by the {@code @Scheduled}
 * annotation of TriageSweepJob, which carries their defaults.
 *
 * @param minQueue with fewer waiting tickets than this, the queue is shown in arrival order
 */
@ConfigurationProperties(prefix = "triage")
public record TriageProperties(@DefaultValue("2") int minQueue, @DefaultValue Aging aging,
                               @DefaultValue Bands bands, @DefaultValue Waiting waiting,
                               @DefaultValue Rules rules, @DefaultValue Urgency urgency,
                               @DefaultValue Sweep sweep, @DefaultValue Prompt prompt) {

    public TriageProperties {
        notNegative(minQueue, "triage.min-queue");
    }

    /**
     * Waiting time raises a ticket in the queue. The points are added when the queue
     * is shown and are never stored in the ticket's score.
     */
    public record Aging(@DefaultValue("1") double pointsPerHour, @DefaultValue("20") int maxPoints) {

        public Aging {
            if (Double.isNaN(pointsPerHour) || pointsPerHour < 0) {
                throw new IllegalStateException("triage.aging.points-per-hour must not be negative");
            }
            notNegative(maxPoints, "triage.aging.max-points");
        }
    }

    /** The lowest score of each priority. A score below {@code medium} is LOW. */
    public record Bands(@DefaultValue("80") int critical, @DefaultValue("60") int high,
                        @DefaultValue("35") int medium) {

        public Bands {
            if (!(100 >= critical && critical > high && high > medium && medium > 0)) {
                throw new IllegalStateException(
                        "triage.bands must satisfy 100 >= critical > high > medium > 0");
            }
        }
    }

    /**
     * How long a ticket of each priority may wait before it turns amber and then red.
     * A ticket that is still being assessed uses the medium values.
     */
    public record Waiting(@DefaultValue("15m") Duration criticalAmber, @DefaultValue("30m") Duration criticalRed,
                          @DefaultValue("1h") Duration highAmber, @DefaultValue("4h") Duration highRed,
                          @DefaultValue("4h") Duration mediumAmber, @DefaultValue("1d") Duration mediumRed,
                          @DefaultValue("1d") Duration lowAmber, @DefaultValue("3d") Duration lowRed) {

        public Waiting {
            amberBeforeRed(criticalAmber, criticalRed, "critical");
            amberBeforeRed(highAmber, highRed, "high");
            amberBeforeRed(mediumAmber, mediumRed, "medium");
            amberBeforeRed(lowAmber, lowRed, "low");
        }

        private static void amberBeforeRed(Duration amber, Duration red, String priority) {
            if (amber == null || red == null || amber.isNegative() || red.isNegative()) {
                throw new IllegalStateException(
                        "triage.waiting." + priority + "-amber and -red must be set and not negative");
            }
            if (amber.compareTo(red) >= 0) {
                throw new IllegalStateException("triage.waiting." + priority + "-amber must be shorter than "
                        + "triage.waiting." + priority + "-red");
            }
        }
    }

    /**
     * The rule-based score: points added to the category weight, and the words that
     * hint at danger or at lost access. A word alone never makes a ticket urgent.
     */
    public record Rules(@DefaultValue("10") int criticalLocationPoints,
                        @DefaultValue("10") int noAlternativePoints,
                        @DefaultValue({"trapped", "stuck", "caught", "fire", "smoke", "injured", "bleeding",
                                "unconscious", "electric shock"}) List<String> dangerKeywords,
                        @DefaultValue({"lift", "elevator", "only access", "wheelchair", "locked out",
                                "cannot enter"}) List<String> accessKeywords) {

        public Rules {
            notNegative(criticalLocationPoints, "triage.rules.critical-location-points");
            notNegative(noAlternativePoints, "triage.rules.no-alternative-points");
            dangerKeywords = cleaned(dangerKeywords);
            accessKeywords = cleaned(accessKeywords);
        }

        /** Lower case, without surrounding spaces and without empty entries. */
        private static List<String> cleaned(List<String> keywords) {
            if (keywords == null) {
                return List.of();
            }
            return keywords.stream()
                    .filter(keyword -> keyword != null && !keyword.isBlank())
                    .map(keyword -> keyword.strip().toLowerCase(Locale.ROOT))
                    .distinct()
                    .toList();
        }
    }

    /**
     * @param clusterMinReports  active reports at one location that count as a cluster
     * @param lifeSafetyMinScore the lowest score a life-safety ticket can have
     */
    public record Urgency(@DefaultValue("3") int clusterMinReports, @DefaultValue("90") int lifeSafetyMinScore) {

        public Urgency {
            notNegative(clusterMinReports, "triage.urgency.cluster-min-reports");
            if (lifeSafetyMinScore < 0 || lifeSafetyMinScore > 100) {
                throw new IllegalStateException("triage.urgency.life-safety-min-score must be 0 to 100");
            }
        }
    }

    /**
     * @param batchSize how many tickets that still wait for an assessment one sweep picks up;
     *                  at least 1, because 0 would switch the sweep off without a word
     */
    public record Sweep(@DefaultValue("20") int batchSize) {

        public Sweep {
            if (batchSize < 1) {
                throw new IllegalStateException("triage.sweep.batch-size must be at least 1");
            }
        }
    }

    /**
     * What is sent to the model once it is called.
     *
     * @param maxOpenTickets      how many open tickets go along for the duplicate check
     * @param descriptionMaxChars the longest description that is sent
     */
    public record Prompt(@DefaultValue("30") int maxOpenTickets, @DefaultValue("2000") int descriptionMaxChars) {

        public Prompt {
            notNegative(maxOpenTickets, "triage.prompt.max-open-tickets");
            notNegative(descriptionMaxChars, "triage.prompt.description-max-chars");
        }
    }

    private static void notNegative(int value, String key) {
        if (value < 0) {
            throw new IllegalStateException(key + " must not be negative");
        }
    }
}
