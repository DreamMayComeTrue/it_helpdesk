package com.rootcause.fixdesk.report;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * The days a report covers, both ends included. It is always a usable range: text
 * that is no date, a date outside the allowed years, an end before the start or
 * a span that is too long gives the default range (the last 30 days) and a fixed
 * message. Nothing a person typed is kept or repeated in a message.
 *
 * @param errors what was wrong with the dates that arrived; empty when they were used
 */
public record ReportRange(LocalDate from, LocalDate to, List<String> errors) {

    /** No report starts before this day. */
    static final LocalDate EARLIEST = LocalDate.of(2020, 1, 1);
    /** The default range: today and the 29 days before it. */
    static final int DEFAULT_DAYS = 30;
    /** The longest range, counted in days with both ends. */
    static final int MAX_DAYS = 366;
    /** "2026-12-08" is ten characters; longer text is never parsed. */
    private static final int DATE_LENGTH = 10;

    static final String FROM_INVALID = "The start date is not a valid date.";
    static final String TO_INVALID = "The end date is not a valid date.";
    static final String FROM_TOO_EARLY = "The start date cannot be before 1 January 2020.";
    static final String TO_IN_FUTURE = "The end date cannot be after today.";
    static final String FROM_AFTER_TO = "The start date cannot be after the end date.";
    static final String TOO_LONG = "The range cannot be longer than 366 days.";

    public ReportRange {
        if (from == null || to == null) {
            throw new IllegalArgumentException("A report range needs both dates");
        }
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw new IllegalArgumentException("A report range is 1 to " + MAX_DAYS + " days long");
        }
        errors = errors == null ? List.of() : List.copyOf(errors);
    }

    /**
     * @param from  the start date as it arrived (yyyy-MM-dd); null or blank means the default
     * @param to    the end date as it arrived; null or blank means today
     * @param today the current day; no range ends after it
     */
    public static ReportRange parse(String from, String to, LocalDate today) {
        LocalDate defaultTo = today;
        LocalDate defaultFrom = today.minusDays(DEFAULT_DAYS - 1L);
        List<String> errors = new ArrayList<>();

        LocalDate start = date(from, defaultFrom, FROM_INVALID, errors);
        LocalDate end = date(to, defaultTo, TO_INVALID, errors);
        if (errors.isEmpty()) {
            if (start.isBefore(EARLIEST)) {
                errors.add(FROM_TOO_EARLY);
            }
            if (end.isAfter(today)) {
                errors.add(TO_IN_FUTURE);
            }
            if (start.isAfter(end)) {
                errors.add(FROM_AFTER_TO);
            } else if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
                errors.add(TOO_LONG);
            }
        }
        if (!errors.isEmpty()) {
            // One wrong date resets both: half of a range a person did not ask for helps nobody.
            return new ReportRange(defaultFrom, defaultTo, errors);
        }
        return new ReportRange(start, end, errors);
    }

    private static LocalDate date(String text, LocalDate whenBlank, String message, List<String> errors) {
        if (text == null || text.isBlank()) {
            return whenBlank;
        }
        String value = text.strip();
        if (value.length() <= DATE_LENGTH) {
            try {
                // Strict: 2026-02-30 and 2026-13-01 are refused, not moved to a nearby day.
                return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
            } catch (DateTimeParseException e) {
                // Falls through to the fixed message; the text itself is not kept.
            }
        }
        errors.add(message);
        return whenBlank;
    }

    /** The first moment of the range. */
    public LocalDateTime start() {
        return from.atStartOfDay();
    }

    /** The first moment after the range: the queries use "created_at &lt; this". */
    public LocalDateTime endExclusive() {
        return to.plusDays(1).atStartOfDay();
    }

    /** Every day of the range in order, at most 366. */
    public List<LocalDate> days() {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            days.add(day);
        }
        return List.copyOf(days);
    }
}
