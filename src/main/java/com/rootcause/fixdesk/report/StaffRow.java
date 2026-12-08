package com.rootcause.fixdesk.report;

/**
 * One technician (or an admin who holds tickets) and the tickets reported in the range
 * that are assigned to them.
 *
 * @param openNow   of those, how many are OPEN or IN_PROGRESS now
 * @param resolved  of those, how many are RESOLVED or CLOSED now
 * @param avgRating the mean rating of those tickets, or null when none was rated
 * @param ratings   how many of them were rated
 */
public record StaffRow(long id, String name, String role, boolean active, long assigned, long openNow,
                       long resolved, Double avgRating, long ratings) {

    /** "4.0", or "No ratings yet". */
    public String averageLabel() {
        return new RatingSummary(avgRating, ratings).averageLabel();
    }

    public boolean admin() {
        return "ADMIN".equals(role);
    }
}
