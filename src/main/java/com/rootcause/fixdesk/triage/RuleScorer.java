package com.rootcause.fixdesk.triage;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

/**
 * The rule-based assessment: a score from the category weight, the location and
 * the reporter's "another way" answer, and two hints from keywords in the text.
 * It reads nothing but its input and its settings, so the same ticket always
 * gets the same result.
 *
 * <p>The ticket text is only searched for the configured words. Nothing a
 * reporter writes can raise the score, and a word alone never makes a ticket
 * urgent: UrgencyEvaluator also needs the reporter's own form answer or a fact
 * about the location.
 */
@Component
public class RuleScorer {

    static final int REASON_MAX = 200;

    private final TriageProperties properties;

    public RuleScorer(TriageProperties properties) {
        this.properties = properties;
    }

    public Assessment score(TriageInput in) {
        TriageProperties.Rules rules = properties.rules();
        boolean noAlternative = !in.formHasAlternative();

        int raw = in.categoryWeight()
                + (in.locationCritical() ? rules.criticalLocationPoints() : 0)
                + (noAlternative ? rules.noAlternativePoints() : 0);
        // Waiting time is not part of the stored score: the queue adds it once, when it is shown.
        int score = Math.max(0, Math.min(100, raw));
        Priority priority = band(score, properties.bands());

        String text = (text(in.title()) + " " + text(in.description())).toLowerCase(Locale.ROOT);
        boolean dangerWords = containsAny(text, rules.dangerKeywords());
        boolean accessWords = containsAny(text, rules.accessKeywords());
        boolean dangerNow = in.formInDanger() && dangerWords;
        boolean soleAccessLost = noAlternative && (in.locationCritical() || accessWords);

        // Fixed phrases and numbers only: never a word of the ticket.
        StringBuilder reason = new StringBuilder("Rules: category weight ").append(in.categoryWeight());
        if (in.locationCritical()) {
            reason.append(", critical location");
        }
        if (noAlternative) {
            reason.append(", no alternative route");
        }
        if (dangerNow) {
            reason.append(", danger words in the text");
        }
        if (noAlternative && accessWords) {
            reason.append(", access words in the text");
        }
        return new Assessment(priority, score, truncate(reason.toString()), dangerNow, soleAccessLost,
                PrioritySource.RULES, null, null);
    }

    /** The priority a score falls into. */
    public static Priority band(int score, TriageProperties.Bands bands) {
        if (score >= bands.critical()) {
            return Priority.CRITICAL;
        }
        if (score >= bands.high()) {
            return Priority.HIGH;
        }
        if (score >= bands.medium()) {
            return Priority.MEDIUM;
        }
        return Priority.LOW;
    }

    /** The lowest and the highest score of a priority, both included. */
    public static int[] bandRange(Priority priority, TriageProperties.Bands bands) {
        return switch (priority) {
            case CRITICAL -> new int[] {bands.critical(), 100};
            case HIGH -> new int[] {bands.high(), bands.critical() - 1};
            case MEDIUM -> new int[] {bands.medium(), bands.high() - 1};
            case LOW -> new int[] {0, bands.medium() - 1};
        };
    }

    /**
     * True when the text holds one of the keywords as a whole word or phrase.
     * "fire" is found in "there is a fire" and not in "firewall".
     */
    static boolean containsAny(String lowerCaseText, List<String> keywords) {
        for (String keyword : keywords) {
            if (containsWord(lowerCaseText, keyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsWord(String text, String keyword) {
        if (keyword.isEmpty()) {
            return false;
        }
        for (int at = text.indexOf(keyword); at >= 0; at = text.indexOf(keyword, at + 1)) {
            int end = at + keyword.length();
            boolean startsAWord = at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1));
            boolean endsAWord = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (startsAWord && endsAWord) {
                return true;
            }
        }
        return false;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String reason) {
        return reason.length() <= REASON_MAX ? reason : reason.substring(0, REASON_MAX);
    }
}
