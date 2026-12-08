package com.rootcause.fixdesk.report;

import java.util.List;

/**
 * Everything the admin dashboard shows for one range. There is no false-alarm
 * figure on purpose: nothing in the database marks a ticket as a false alarm, so
 * the page says "not recorded yet" instead of showing a number.
 *
 * @param total tickets reported in the range (the sum of {@code byStatus})
 */
public record AdminDashboard(ReportRange range, long total, List<CountRow> byStatus, List<CountRow> byPriority,
                             List<CountRow> byCategory, List<CountRow> bySource, List<TrendPoint> trend,
                             List<StaffRow> staff, RatingSummary rating) {

    public AdminDashboard {
        byStatus = List.copyOf(byStatus);
        byPriority = List.copyOf(byPriority);
        byCategory = List.copyOf(byCategory);
        bySource = List.copyOf(bySource);
        trend = List.copyOf(trend);
        staff = List.copyOf(staff);
    }

    /** The count charts have something to draw: a ticket was reported in the range. */
    public boolean countCharts() {
        return total > 0;
    }

    /**
     * The trend chart has something to draw: a ticket was reported or a resolution was made on a day
     * of the range. A resolution may belong to a ticket reported before the range, so this does not
     * depend on {@link #total()}.
     */
    public boolean trendChart() {
        return trend.stream().anyMatch(point -> point.created() > 0 || point.resolved() > 0);
    }

    /** True when the range holds no reported ticket and no resolution: the page then says so. */
    public boolean nothingToShow() {
        return !countCharts() && !trendChart();
    }
}
