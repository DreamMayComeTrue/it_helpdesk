package com.rootcause.fixdesk.report;

import java.time.LocalDateTime;
import java.util.List;

/**
 * The numbers of the report pages. Every method only reads, every query is bounded
 * by the date range ({@code start} included, {@code end} excluded), and the counts
 * are of tickets reported (created) in that range unless a method says otherwise.
 * The count methods return the stored value as key and label, with no colour; the
 * service puts them in order and names them.
 */
public interface ReportDao {

    /** Tickets per status. At most five rows: the statuses the schema allows. */
    List<CountRow> statusCounts(LocalDateTime start, LocalDateTime end);

    /** Tickets per priority. At most five rows. */
    List<CountRow> priorityCounts(LocalDateTime start, LocalDateTime end);

    /** Every category by name with its tickets, also a category with none. */
    List<CountRow> categoryCounts(LocalDateTime start, LocalDateTime end, int limit);

    /** Tickets per source of their priority (AI, RULES, ADMIN); the key is null for a ticket not assessed yet. */
    List<CountRow> sourceCounts(LocalDateTime start, LocalDateTime end);

    /** Tickets reported per day; days without one are missing. */
    List<DayCount> createdPerDay(LocalDateTime start, LocalDateTime end, int limit);

    /** Changes to RESOLVED made per day, of any ticket; a ticket resolved twice counts twice. */
    List<DayCount> resolvedPerDay(LocalDateTime start, LocalDateTime end, int limit);

    /** Every technician, and each admin who holds a ticket of the range, by name. */
    List<StaffRow> staff(LocalDateTime start, LocalDateTime end, int limit);

    /** The mean rating of the rated tickets of the range. */
    RatingSummary rating(LocalDateTime start, LocalDateTime end);

    /** As {@link #statusCounts}, for the tickets assigned to one person. */
    List<CountRow> myStatusCounts(long assigneeId, LocalDateTime start, LocalDateTime end);

    /** Changes to RESOLVED that one person made, per day. */
    List<DayCount> myResolvedPerDay(long userId, LocalDateTime start, LocalDateTime end, int limit);

    /** As {@link #rating}, for the tickets assigned to one person. */
    RatingSummary myRating(long assigneeId, LocalDateTime start, LocalDateTime end);

    /** The ticket list of the range, oldest first, without the reporter. */
    List<TicketExportRow> ticketsForExport(LocalDateTime start, LocalDateTime end, int limit);
}
