package com.rootcause.fixdesk.report;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * Reports and the dashboard (Module 7). An admin sees the figures of the whole
 * helpdesk and may download them; a technician sees only their own. The pages only
 * read. The download is the one thing that is written down: one audit row that
 * says who exported what range, never a title or a name.
 */
public interface ReportService {

    /**
     * The range the two dates mean, with today taken from the clock. Dates that cannot be
     * used give the last 30 days and a message in {@link ReportRange#errors()}.
     *
     * @param from the start date as it arrived; may be null
     * @param to   the end date as it arrived; may be null
     */
    ReportRange range(String from, String to);

    /**
     * @param ip the address the request came from, for the audit row of a refusal
     * @throws com.rootcause.fixdesk.common.ForbiddenException for anyone but an admin
     *         (audited ACCESS_DENIED "reports dashboard")
     */
    AdminDashboard adminDashboard(SessionUser actor, ReportRange range, String ip);

    /**
     * The actor's own figures. Whose figures are shown is decided by the session alone.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException for anyone but a technician
     *         (audited ACCESS_DENIED "reports performance")
     */
    TechnicianPerformance myPerformance(SessionUser actor, ReportRange range, String ip);

    /**
     * Builds the download and records it (REPORT_EXPORTED).
     *
     * @param type "summary" or "tickets", as it arrived
     * @throws com.rootcause.fixdesk.common.ForbiddenException for anyone but an admin
     *         (audited ACCESS_DENIED "reports export")
     * @throws InvalidExportException  for an unknown type, and for a range whose dates were refused (or no
     *         range); thrown for these two cases only, before anything is read or written
     * @throws ExportTooLargeException when the ticket list of the range has more than 5,000 rows
     */
    CsvFile export(SessionUser actor, String type, ReportRange range, String ip);
}
