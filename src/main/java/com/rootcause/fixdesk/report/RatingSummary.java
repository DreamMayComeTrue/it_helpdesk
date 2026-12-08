package com.rootcause.fixdesk.report;

import java.util.Locale;

/**
 * @param average the mean of the ratings (1 to 5), or null when there is none
 * @param count   how many tickets were rated
 */
public record RatingSummary(Double average, long count) {

    static final String NO_RATINGS = "No ratings yet";

    /** "4.0", or "No ratings yet". */
    public String averageLabel() {
        return average == null || count == 0 ? NO_RATINGS : oneDecimal(average);
    }

    /** One decimal with a point, whatever the language of the server. */
    static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
