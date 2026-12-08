package com.rootcause.fixdesk.report;

import java.util.List;

/**
 * What one technician sees about their own work. It holds no name and no figure of
 * anybody else.
 *
 * @param assigned tickets reported in the range that are assigned to the technician
 * @param trend    resolutions the technician made per day; {@code created} is always 0 and is not shown
 */
public record TechnicianPerformance(ReportRange range, long assigned, List<CountRow> byStatus,
                                    List<TrendPoint> trend, RatingSummary rating) {

    public TechnicianPerformance {
        byStatus = List.copyOf(byStatus);
        trend = List.copyOf(trend);
    }

    /** Of the assigned tickets, how many are RESOLVED or CLOSED now: the same count as the admin's staff table. */
    public long resolved() {
        return byStatus.stream()
                .filter(row -> "RESOLVED".equals(row.key()) || "CLOSED".equals(row.key()))
                .mapToLong(CountRow::count).sum();
    }

    /** The status chart has something to draw: a ticket reported in the range is assigned to the technician. */
    public boolean statusChart() {
        return assigned > 0;
    }

    /**
     * The trend chart has something to draw: a resolution was made on a day of the range. The ticket
     * may have been reported before the range, so this does not depend on {@link #assigned()}.
     */
    public boolean trendChart() {
        return trend.stream().anyMatch(point -> point.resolved() > 0);
    }

    /** True when the range holds no assigned ticket and no resolution: the page then says so. */
    public boolean nothingToShow() {
        return !statusChart() && !trendChart();
    }
}
