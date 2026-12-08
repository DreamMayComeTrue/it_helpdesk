package com.rootcause.fixdesk.report;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

/**
 * Report data for tests, also for the tests of other packages whose web slice holds
 * the ReportController (the admin start page is /reports).
 */
public final class ReportFixtures {

    /** The day every fixture calls today. */
    public static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");
    private static final SessionUser AN_ADMIN = new SessionUser(1, "Admin", Role.ADMIN);
    private static final SessionUser A_TECHNICIAN = new SessionUser(20, "Farid", Role.TECHNICIAN);

    private ReportFixtures() {
    }

    /** A clock that stands still at noon of {@link #TODAY}. */
    public static Clock clock() {
        return Clock.fixed(TODAY.atTime(12, 0).atZone(ZONE).toInstant(), ZONE);
    }

    /** The last 30 days: 2026-11-09 to 2026-12-08, no errors. */
    public static ReportRange defaultRange() {
        return ReportRange.parse(null, null, TODAY);
    }

    public static ReportRange range(String from, String to) {
        return ReportRange.parse(from, to, TODAY);
    }

    /** What the service returns when the database holds no ticket: every count 0, no staff, no rating. */
    public static AdminDashboard emptyDashboard() {
        return serviceOverAnEmptyDatabase().adminDashboard(AN_ADMIN, defaultRange(), null);
    }

    /** What the service returns for a technician without a ticket. */
    public static TechnicianPerformance emptyPerformance() {
        return serviceOverAnEmptyDatabase().myPerformance(A_TECHNICIAN, defaultRange(), null);
    }

    /** Makes a mocked ReportService answer every page request with the default range and no tickets. */
    public static void stubEmpty(ReportService reportService) {
        // Built first: the fixtures use a mock of their own, which must not start inside a stubbing.
        ReportRange range = defaultRange();
        AdminDashboard dashboard = emptyDashboard();
        TechnicianPerformance performance = emptyPerformance();
        when(reportService.range(any(), any())).thenReturn(range);
        when(reportService.adminDashboard(any(), any(), any())).thenReturn(dashboard);
        when(reportService.myPerformance(any(), any(), any())).thenReturn(performance);
    }

    /** A dashboard with tickets, staff and ratings, for the pages. */
    public static AdminDashboard dashboard() {
        ReportRange range = defaultRange();
        List<CountRow> byStatus = List.of(
                new CountRow("OPEN", "Open", 8, "primary"),
                new CountRow("IN_PROGRESS", "In progress", 0, "warning"),
                new CountRow("RESOLVED", "Resolved", 2, "info"),
                new CountRow("CLOSED", "Closed", 6, "success"),
                new CountRow("CANCELLED", "Cancelled", 1, "secondary"));
        List<CountRow> byPriority = List.of(
                new CountRow("CRITICAL", "Critical", 1, "danger"),
                new CountRow("HIGH", "High", 4, "warning"),
                new CountRow("MEDIUM", "Medium", 6, "info"),
                new CountRow("LOW", "Low", 6, "success"),
                new CountRow("PENDING", "Pending", 0, "secondary"));
        List<CountRow> byCategory = List.of(
                new CountRow("Account", "Account", 2, null),
                new CountRow("Network", "Network", 5, null),
                new CountRow("Printer", "Printer", 10, null));
        List<CountRow> bySource = List.of(
                new CountRow("AI", "AI", 0, "primary"),
                new CountRow("RULES", "Rules", 16, "info"),
                new CountRow("ADMIN", "Admin", 1, "warning"),
                new CountRow("NOT_ASSESSED", "Not assessed yet", 0, "secondary"));
        List<TrendPoint> trend = range.days().stream()
                .map(day -> new TrendPoint(day, day.equals(TODAY) ? 7 : 0, day.equals(TODAY.minusDays(3)) ? 2 : 0))
                .toList();
        List<StaffRow> staff = List.of(
                new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 0, 4, 4.0, 2),
                new StaffRow(21, "Kumar", "TECHNICIAN", false, 1, 0, 1, null, 0),
                new StaffRow(1, "Noraini Hassan", "ADMIN", true, 2, 2, 0, null, 0));
        return new AdminDashboard(range, 17, byStatus, byPriority, byCategory, bySource, trend, staff,
                new RatingSummary(3.6, 5));
    }

    /** A technician with four tickets, two of them rated. */
    public static TechnicianPerformance performance() {
        ReportRange range = defaultRange();
        List<CountRow> byStatus = List.of(
                new CountRow("OPEN", "Open", 0, "primary"),
                new CountRow("IN_PROGRESS", "In progress", 0, "warning"),
                new CountRow("RESOLVED", "Resolved", 1, "info"),
                new CountRow("CLOSED", "Closed", 3, "success"),
                new CountRow("CANCELLED", "Cancelled", 0, "secondary"));
        List<TrendPoint> trend = range.days().stream()
                .map(day -> new TrendPoint(day, 0, day.equals(TODAY.minusDays(3)) ? 1 : 0))
                .toList();
        return new TechnicianPerformance(range, 4, byStatus, trend, new RatingSummary(4.0, 2));
    }

    private static ReportService serviceOverAnEmptyDatabase() {
        // A mocked DAO answers every list with an empty one.
        return new ReportServiceImpl(mock(ReportDao.class), mock(AuditService.class), clock());
    }
}
