package com.rootcause.fixdesk.report;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Service;

/**
 * RoleGuard keeps users off /reports and technicians off /reports/export; both rules
 * are checked here again. A technician's figures are always those of the person in
 * the session: no method takes the id of somebody else.
 */
@Service
public class ReportServiceImpl implements ReportService {

    /** How many rows each list reads at most. */
    static final int CATEGORY_LIMIT = 50;
    static final int STAFF_LIMIT = 200;
    /** A range is at most 366 days long, so 400 never cuts a trend. */
    static final int DAY_LIMIT = 400;
    /** The most tickets one download holds. */
    static final int EXPORT_MAX_ROWS = 5000;

    /** Audit detail of a refused attempt. Fixed text, never anything from the request. */
    static final String DENIED_DASHBOARD = "reports dashboard";
    static final String DENIED_PERFORMANCE = "reports performance";
    static final String DENIED_EXPORT = "reports export";

    static final String EXPORTED = "REPORT_EXPORTED";

    static final String NOT_ASSESSED_KEY = "NOT_ASSESSED";
    static final String NOT_ASSESSED_LABEL = "Not assessed yet";
    static final String NOT_RECORDED = "not recorded";
    static final String NONE = "none";

    /** One value a count can have, in the order the page shows them. */
    private record Slot(String key, String label, String colour) {
    }

    private static final List<Slot> STATUSES = List.of(
            new Slot("OPEN", "Open", "primary"),
            new Slot("IN_PROGRESS", "In progress", "warning"),
            new Slot("RESOLVED", "Resolved", "info"),
            new Slot("CLOSED", "Closed", "success"),
            new Slot("CANCELLED", "Cancelled", "secondary"));

    private static final List<Slot> PRIORITIES = List.of(
            new Slot("CRITICAL", "Critical", "danger"),
            new Slot("HIGH", "High", "warning"),
            new Slot("MEDIUM", "Medium", "info"),
            new Slot("LOW", "Low", "success"),
            new Slot("PENDING", "Pending", "secondary"));

    /** AI is always listed, so the page shows it as 0 while no model is connected. */
    private static final List<Slot> SOURCES = List.of(
            new Slot("AI", "AI", "primary"),
            new Slot("RULES", "Rules", "info"),
            new Slot("ADMIN", "Admin", "warning"),
            new Slot(NOT_ASSESSED_KEY, NOT_ASSESSED_LABEL, "secondary"));

    private static final DateTimeFormatter CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final List<String> SUMMARY_HEADER = List.of("section", "label", "value");
    private static final List<String> TICKETS_HEADER = List.of("id", "created_at", "title", "category", "building",
            "location", "status", "priority", "priority_source", "urgency_level", "assignee", "closed_at", "rating");

    private final ReportDao reportDao;
    private final AuditService auditService;
    private final Clock clock;

    public ReportServiceImpl(ReportDao reportDao, AuditService auditService, Clock clock) {
        this.reportDao = reportDao;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    public ReportRange range(String from, String to) {
        return ReportRange.parse(from, to, LocalDate.now(clock));
    }

    // ---- the pages: read only ----

    @Override
    public AdminDashboard adminDashboard(SessionUser actor, ReportRange range, String ip) {
        requireAdmin(actor, DENIED_DASHBOARD, ip);
        return dashboard(Objects.requireNonNull(range, "range"));
    }

    @Override
    public TechnicianPerformance myPerformance(SessionUser actor, ReportRange range, String ip) {
        if (actor == null) {
            throw new ForbiddenException("Log in to see your performance");
        }
        if (!actor.isTechnician()) {
            denied(actor, DENIED_PERFORMANCE, ip);
        }
        Objects.requireNonNull(range, "range");
        LocalDateTime start = range.start();
        LocalDateTime end = range.endExclusive();
        // The person in the session, in all three queries.
        long me = actor.id();

        List<CountRow> byStatus = filled(reportDao.myStatusCounts(me, start, end), STATUSES);
        List<TrendPoint> trend = trend(range, List.of(), reportDao.myResolvedPerDay(me, start, end, DAY_LIMIT));
        return new TechnicianPerformance(range, sum(byStatus), byStatus, trend,
                orNone(reportDao.myRating(me, start, end)));
    }

    private AdminDashboard dashboard(ReportRange range) {
        LocalDateTime start = range.start();
        LocalDateTime end = range.endExclusive();

        List<CountRow> byStatus = filled(reportDao.statusCounts(start, end), STATUSES);
        List<CountRow> byPriority = filled(reportDao.priorityCounts(start, end), PRIORITIES);
        List<CountRow> byCategory = rows(reportDao.categoryCounts(start, end, CATEGORY_LIMIT));
        List<CountRow> bySource = filled(reportDao.sourceCounts(start, end), SOURCES);
        List<TrendPoint> trend = trend(range, rows(reportDao.createdPerDay(start, end, DAY_LIMIT)),
                reportDao.resolvedPerDay(start, end, DAY_LIMIT));
        List<StaffRow> staff = rows(reportDao.staff(start, end, STAFF_LIMIT));
        RatingSummary rating = orNone(reportDao.rating(start, end));

        return new AdminDashboard(range, sum(byStatus), byStatus, byPriority, byCategory, bySource, trend, staff,
                rating);
    }

    // ---- the download ----

    @Override
    public CsvFile export(SessionUser actor, String type, ReportRange range, String ip) {
        requireAdmin(actor, DENIED_EXPORT, ip);
        ExportType exportType = ExportType.of(type)
                .orElseThrow(() -> new InvalidExportException("Unknown export type"));
        if (range == null || !range.errors().isEmpty()) {
            // Never the default range in place of dates that were refused: the file would not be what was asked for.
            throw new InvalidExportException("The export range is not valid");
        }

        List<List<String>> lines = exportType == ExportType.TICKETS ? ticketLines(range) : summaryLines(range);
        byte[] body = CsvWriter.toBytes(lines);

        // The type, the two dates and a number: no title and no name ever reaches the audit log.
        int dataRows = lines.size() - 1;
        auditService.log(actor.id(), EXPORTED, null, null,
                "type=" + exportType.key() + " from=" + range.from() + " to=" + range.to() + " rows=" + dataRows, ip);
        // An enum key and two validated dates: nothing a person typed is part of the file name.
        String filename = "fixdesk-" + exportType.key() + "-" + range.from() + "-to-" + range.to() + ".csv";
        return new CsvFile(filename, body);
    }

    private List<List<String>> ticketLines(ReportRange range) {
        // One more than a download holds: getting it back means there are too many.
        List<TicketExportRow> tickets = rows(reportDao.ticketsForExport(range.start(), range.endExclusive(),
                EXPORT_MAX_ROWS + 1));
        if (tickets.size() > EXPORT_MAX_ROWS) {
            throw new ExportTooLargeException("More than " + EXPORT_MAX_ROWS + " tickets in the range");
        }
        List<List<String>> lines = new ArrayList<>();
        lines.add(TICKETS_HEADER);
        for (TicketExportRow t : tickets) {
            lines.add(List.of(
                    Long.toString(t.id()), time(t.createdAt()), text(t.title()), text(t.category()),
                    text(t.building()), text(t.location()), text(t.status()), text(t.priority()),
                    text(t.prioritySource()), text(t.urgencyLevel()), text(t.assignee()), time(t.closedAt()),
                    t.rating() == null ? "" : t.rating().toString()));
        }
        return lines;
    }

    private List<List<String>> summaryLines(ReportRange range) {
        AdminDashboard dashboard = dashboard(range);
        List<List<String>> lines = new ArrayList<>();
        lines.add(SUMMARY_HEADER);
        section(lines, "Status", dashboard.byStatus());
        section(lines, "Priority", dashboard.byPriority());
        section(lines, "Category", dashboard.byCategory());
        section(lines, "Source", dashboard.bySource());
        for (StaffRow person : dashboard.staff()) {
            lines.add(List.of("Staff assigned", text(person.name()), Long.toString(person.assigned())));
            lines.add(List.of("Staff resolved", text(person.name()), Long.toString(person.resolved())));
            lines.add(List.of("Staff average rating", text(person.name()),
                    average(new RatingSummary(person.avgRating(), person.ratings()))));
        }
        lines.add(List.of("Rating", "average", average(dashboard.rating())));
        lines.add(List.of("Rating", "count", Long.toString(dashboard.rating().count())));
        // Nothing in the database marks a false alarm, so there is no number to give.
        lines.add(List.of("False alarms", "count", NOT_RECORDED));
        lines.add(List.of("Range", "from", range.from().toString()));
        lines.add(List.of("Range", "to", range.to().toString()));
        return lines;
    }

    private static void section(List<List<String>> lines, String name, List<CountRow> rows) {
        for (CountRow row : rows) {
            lines.add(List.of(name, text(row.label()), Long.toString(row.count())));
        }
    }

    private static String average(RatingSummary rating) {
        return rating.average() == null || rating.count() == 0 ? NONE : RatingSummary.oneDecimal(rating.average());
    }

    private static String time(LocalDateTime value) {
        return value == null ? "" : CSV_TIME.format(value);
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    // ---- counts ----

    /**
     * Every value of the list in its fixed order, with 0 where the database returned no
     * row. A key that is not in the list is left out; a null key is "not assessed yet".
     */
    private static List<CountRow> filled(List<CountRow> counted, List<Slot> slots) {
        Map<String, Long> byKey = new HashMap<>();
        for (CountRow row : rows(counted)) {
            byKey.merge(row.key() == null ? NOT_ASSESSED_KEY : row.key(), row.count(), Long::sum);
        }
        List<CountRow> filled = new ArrayList<>();
        for (Slot slot : slots) {
            filled.add(new CountRow(slot.key(), slot.label(), byKey.getOrDefault(slot.key(), 0L), slot.colour()));
        }
        return filled;
    }

    /** One point for every day of the range, so a day on which nothing happened counts 0. */
    private static List<TrendPoint> trend(ReportRange range, List<DayCount> created, List<DayCount> resolved) {
        Map<LocalDate, Long> createdOn = byDay(created);
        Map<LocalDate, Long> resolvedOn = byDay(resolved);
        List<TrendPoint> points = new ArrayList<>();
        for (LocalDate day : range.days()) {
            points.add(new TrendPoint(day, createdOn.getOrDefault(day, 0L), resolvedOn.getOrDefault(day, 0L)));
        }
        return points;
    }

    private static Map<LocalDate, Long> byDay(List<DayCount> counts) {
        Map<LocalDate, Long> byDay = new HashMap<>();
        for (DayCount count : rows(counts)) {
            byDay.merge(count.day(), count.count(), Long::sum);
        }
        return byDay;
    }

    private static long sum(List<CountRow> rows) {
        return rows.stream().mapToLong(CountRow::count).sum();
    }

    private static <T> List<T> rows(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static RatingSummary orNone(RatingSummary rating) {
        return rating == null ? new RatingSummary(null, 0) : rating;
    }

    // ---- rules ----

    /** RoleGuard is the first lock; somebody who gets past it without the role is recorded here. */
    private void requireAdmin(SessionUser actor, String attempt, String ip) {
        if (actor == null) {
            throw new ForbiddenException("Only admins see the reports");
        }
        if (!actor.isAdmin()) {
            denied(actor, attempt, ip);
        }
    }

    private void denied(SessionUser actor, String attempt, String ip) {
        auditService.log(actor.id(), "ACCESS_DENIED", null, null, attempt, ip);
        throw new ForbiddenException("No access to this report");
    }
}
