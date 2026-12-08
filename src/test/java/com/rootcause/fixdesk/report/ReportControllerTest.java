package com.rootcause.fixdesk.report;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The report pages and the download through MockMvc: the real interceptors and
 * templates, a mocked ReportService. Roles, the answers of the export, and what
 * the two pages render.
 */
@WebMvcTest(controllers = ReportController.class)
class ReportControllerTest {

    private static final String IP = "127.0.0.1";
    private static final String CHART_JS = "<script src=\"/vendor/chartjs/chart.umd.min.js\"></script>";
    private static final String REPORT_CHARTS = "<script src=\"/js/report-charts.js\"></script>";
    private static final String BOOTSTRAP = "<script src=\"/vendor/bootstrap/js/bootstrap.bundle.min.js\"></script>";
    private static final String SUMMARY_FILE = "fixdesk-summary-2026-11-09-to-2026-12-08.csv";
    private static final ReportRange RANGE = ReportFixtures.defaultRange();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ReportService reportService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValidAndTheServiceAnswers() {
        stubActive(userService, USER, TECH, ADMIN);
        AdminDashboard dashboard = ReportFixtures.dashboard();
        TechnicianPerformance performance = ReportFixtures.performance();
        when(reportService.range(any(), any())).thenReturn(RANGE);
        when(reportService.adminDashboard(any(), any(), any())).thenReturn(dashboard);
        when(reportService.myPerformance(any(), any(), any())).thenReturn(performance);
    }

    // ---- helpers ----

    private String page(MockHttpServletRequestBuilder request, String viewName) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name(viewName))
                .andReturn().getResponse().getContentAsString();
    }

    private String dashboardPage() throws Exception {
        return page(get("/reports").session(session(ADMIN)), "report/dashboard");
    }

    private String performancePage() throws Exception {
        return page(get("/reports").session(session(TECH)), "report/performance");
    }

    private static MockHttpServletRequestBuilder export(SessionUser who, String type) {
        return post("/reports/export").session(session(who)).param("_csrf", TOKEN).param("type", type)
                .param("from", "2026-11-09").param("to", "2026-12-08");
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    /** The whole opening tag that carries {@code marker}. */
    private static String tagWith(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as("the page has " + marker).isGreaterThanOrEqualTo(0);
        return html.substring(html.lastIndexOf('<', at), html.indexOf('>', at) + 1);
    }

    /** From the opening tag with this id to the next closing tag of that name. */
    private static String element(String html, String id, String tagName) {
        int at = html.indexOf("id=\"" + id + "\"");
        assertThat(at).as("the page has #" + id).isGreaterThanOrEqualTo(0);
        int from = html.lastIndexOf('<', at);
        int to = html.indexOf("</" + tagName + ">", at);
        assertThat(to).as("#" + id + " is closed").isGreaterThan(at);
        return html.substring(from, to);
    }

    // ---- GET /reports: who gets which page ----

    @Test
    void anAdminGetsTheDashboardWithTheExportFormAndTheDisabledPdfButton() throws Exception {
        String html = dashboardPage();

        assertThat(html).contains("<h1 class=\"h3 mb-3\">Dashboard</h1>").contains("id=\"report-export-form\"")
                .contains("id=\"table-staff\"")
                .contains("<button type=\"button\" class=\"btn btn-outline-secondary\" disabled>PDF (available soon)"
                        + "</button>");
        verify(reportService).adminDashboard(ADMIN, RANGE, IP);
        verify(reportService, never()).myPerformance(any(), any(), any());
    }

    @Test
    void aTechnicianGetsTheirOwnPerformanceWithoutTheExportFormOrTheStaffTable() throws Exception {
        String html = performancePage();

        assertThat(html).contains("<h1 class=\"h3 mb-3\">My performance</h1>").contains("id=\"perf-filter\"")
                .contains("id=\"perf-totals\"").contains("id=\"perf-rating\"")
                .doesNotContain("report-export-form").doesNotContain("table-staff")
                .doesNotContain("/reports/export").doesNotContain("Download CSV").doesNotContain("PDF");
        // The person in the session, and never the admin's figures.
        verify(reportService).myPerformance(TECH, RANGE, IP);
        verify(reportService, never()).adminDashboard(any(), any(), any());
    }

    @Test
    void aUserIsRefusedByTheRoleGuardAndTheRefusalIsAudited() throws Exception {
        mvc.perform(get("/reports").session(session(USER))).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET /reports"), eq(IP));
        verifyNoInteractions(reportService);
    }

    @Test
    void nobodyLoggedInIsSentToTheLoginPage() throws Exception {
        mvc.perform(get("/reports")).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/reports/export").param("type", "summary")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(reportService);
    }

    @Test
    void whenTheServiceRefusesThePageIsThe403Page() throws Exception {
        when(reportService.adminDashboard(any(), any(), any())).thenThrow(new ForbiddenException("no"));

        mvc.perform(get("/reports").session(session(ADMIN))).andExpect(status().isForbidden());
    }

    // ---- GET /reports: the filter ----

    @Test
    void theDatesOfTheRequestGoToTheServiceAndTheValidatedRangeToThePage() throws Exception {
        ReportRange october = ReportFixtures.range("2026-10-01", "2026-10-31");
        when(reportService.range("2026-10-01", "2026-10-31")).thenReturn(october);

        mvc.perform(get("/reports").session(session(ADMIN)).param("from", " 2026-10-01 ").param("to", "2026-10-31"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("rangeErrors", List.of()));

        // Trimmed by the binder; then the service decides what the dates mean.
        verify(reportService).range("2026-10-01", "2026-10-31");
        verify(reportService).adminDashboard(ADMIN, october, IP);
    }

    @Test
    void withoutDatesTheServiceGetsNoDates() throws Exception {
        dashboardPage();

        verify(reportService).range(null, null);
    }

    @Test
    void aRefusedRangeShowsItsMessagesAndTheDefaultDatesInTheFilter() throws Exception {
        ReportRange refused = ReportFixtures.range("2026-12-08", "2026-12-07");
        when(reportService.range("2026-12-08", "2026-12-07")).thenReturn(refused);

        String html = page(get("/reports").session(session(ADMIN)).param("from", "2026-12-08")
                .param("to", "2026-12-07"), "report/dashboard");

        assertThat(element(html, "report-range-errors", "div")).contains("alert alert-warning")
                .contains("<li>The start date cannot be after the end date.</li>");
        assertThat(html).contains("The last 30 days are shown instead.");
        // The filter shows the dates that were used, not the ones that were typed.
        assertThat(tagWith(html, "id=\"from\"")).contains("type=\"date\"").contains("name=\"from\"")
                .contains("value=\"2026-11-09\"");
        assertThat(tagWith(html, "id=\"to\"")).contains("type=\"date\"").contains("name=\"to\"")
                .contains("value=\"2026-12-08\"");
    }

    @Test
    void aTechniciansRefusedRangeShowsItsMessagesToo() throws Exception {
        ReportRange refused = ReportFixtures.range("x", null);
        when(reportService.range("x", null)).thenReturn(refused);

        String html = page(get("/reports").session(session(TECH)).param("from", "x"), "report/performance");

        assertThat(element(html, "perf-range-errors", "div"))
                .contains("<li>The start date is not a valid date.</li>");
    }

    @Test
    void aValidRangeShowsNoMessageBox() throws Exception {
        assertThat(dashboardPage()).doesNotContain("report-range-errors");
        assertThat(performancePage()).doesNotContain("perf-range-errors");
    }

    @Test
    void theFilterIsAGetToTheSamePageWithoutAToken() throws Exception {
        String html = dashboardPage();
        String mine = performancePage();

        assertThat(tagWith(html, "id=\"report-filter\"")).contains("method=\"get\"").contains("action=\"/reports\"");
        assertThat(tagWith(mine, "id=\"perf-filter\"")).contains("method=\"get\"").contains("action=\"/reports\"");
        // Two tokens on the dashboard: the log-out form of the layout and the export form.
        assertThat(count(html, "name=\"_csrf\"")).isEqualTo(2);
        // One on the technician's page: the log-out form.
        assertThat(count(mine, "name=\"_csrf\"")).isEqualTo(1);
    }

    @Test
    void onlyTheTwoDatesAreEverBoundFromTheRequest() throws Exception {
        // Nothing in the request can say whose figures to show: the service gets the session user.
        mvc.perform(get("/reports").session(session(TECH)).param("assigneeId", "1").param("userId", "1")
                        .param("id", "1").param("actor", "1").param("errors", "x").param("role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(view().name("report/performance"));

        verify(reportService).range(null, null);
        verify(reportService).myPerformance(TECH, RANGE, IP);
        verify(reportService, never()).adminDashboard(any(), any(), any());
    }

    // ---- GET /reports: the notice ----

    @Test
    void theTooLargeNoticeShowsItsFixedSentence() throws Exception {
        String html = page(get("/reports").session(session(ADMIN)).param("notice", "export-too-large"),
                "report/dashboard");

        assertThat(html).contains("<div class=\"alert alert-danger\" role=\"alert\">More than 5,000 tickets are in "
                + "this range. Choose a shorter range to export the ticket list.</div>");
    }

    @Test
    void theInvalidNoticeShowsItsFixedSentence() throws Exception {
        String html = page(get("/reports").session(session(ADMIN)).param("notice", "export-invalid"),
                "report/dashboard");

        assertThat(html).contains("<div class=\"alert alert-danger\" role=\"alert\">The export could not be made. "
                + "Check the dates and the export type.</div>");
    }

    @Test
    void anyOtherNoticeIsIgnoredAndNeverShown() throws Exception {
        for (String notice : List.of("<script>alert(1)</script>", "export-too-large ", "EXPORT-INVALID", "x", "")) {
            mvc.perform(get("/reports").session(session(ADMIN)).param("notice", notice))
                    .andExpect(status().isOk())
                    .andExpect(model().attributeDoesNotExist("error"))
                    .andExpect(content().string(not(containsString("alert-danger"))))
                    .andExpect(content().string(not(containsString("alert(1)"))));
        }
    }

    @Test
    void aNoticeOnTheTechniciansPageShowsNothing() throws Exception {
        mvc.perform(get("/reports").session(session(TECH)).param("notice", "export-invalid"))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("error"));
    }

    // ---- POST /reports/export ----

    @Test
    void anAdminWithTheTokenGetsTheSummaryAsACsvDownload() throws Exception {
        byte[] body = CsvWriter.toBytes(List.of(List.of("section", "label", "value")));
        when(reportService.export(ADMIN, "summary", RANGE, IP)).thenReturn(new CsvFile(SUMMARY_FILE, body));

        MvcResult result = mvc.perform(export(ADMIN, "summary"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        allOf(containsString("attachment"), containsString("fixdesk-summary-"))))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + SUMMARY_FILE + "\""))
                // The headers of every page: not kept by the browser, and never guessed to be HTML.
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(body);
        verify(reportService).range("2026-11-09", "2026-12-08");
        verify(reportService).export(ADMIN, "summary", RANGE, IP);
    }

    @Test
    void theTicketListIsADownloadToo() throws Exception {
        byte[] body = "\uFEFF\"id\"\r\n".getBytes(StandardCharsets.UTF_8);
        when(reportService.export(ADMIN, "tickets", RANGE, IP))
                .thenReturn(new CsvFile("fixdesk-tickets-2026-11-09-to-2026-12-08.csv", body));

        mvc.perform(export(ADMIN, "tickets"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"fixdesk-tickets-2026-11-09-to-2026-12-08.csv\""))
                .andExpect(content().bytes(body));
    }

    @Test
    void withoutTheTokenAnAdminsExportIsRefused() throws Exception {
        mvc.perform(post("/reports/export").session(session(ADMIN)).param("type", "summary"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/reports/export").session(session(ADMIN)).param("_csrf", "wrong").param("type", "summary"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(reportService);
    }

    @Test
    void aTechniciansExportIsRefusedByTheRoleGuardEvenWithAValidToken() throws Exception {
        mvc.perform(export(TECH, "summary")).andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /reports/export"),
                eq(IP));
        verifyNoInteractions(reportService);
    }

    @Test
    void aUsersExportIsRefused() throws Exception {
        mvc.perform(export(USER, "summary")).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /reports/export"),
                eq(IP));
        verifyNoInteractions(reportService);
    }

    @Test
    void theExportCannotBeFetchedWithAGet() throws Exception {
        // A link or an image on another site cannot start a download: only the POST is mapped.
        mvc.perform(get("/reports/export").session(session(ADMIN)).param("type", "summary"))
                .andExpect(status().is4xxClientError());

        verify(reportService, never()).export(any(), any(), any(), any());
    }

    @Test
    void anUnknownTypeGoesBackToTheDashboardWithTheInvalidNotice() throws Exception {
        when(reportService.export(ADMIN, "pdf", RANGE, IP)).thenThrow(new InvalidExportException("type"));

        mvc.perform(export(ADMIN, "pdf"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/reports?from=2026-11-09&to=2026-12-08&notice=export-invalid"))
                .andExpect(header().doesNotExist("Content-Disposition"));
    }

    @Test
    void anyOtherFailureOfTheExportIsNotTurnedIntoTheInvalidNotice() {
        // A fault below the service (a DAO, a row mapper, the audit call) is not "check the dates".
        for (RuntimeException fault : List.of(new IllegalArgumentException("not about the request"),
                new IllegalStateException("database is away"))) {
            doThrow(fault).when(reportService).export(ADMIN, "summary", RANGE, IP);

            // No answer at all from the controller: the failure goes on to the container and its error page.
            assertThatThrownBy(() -> mvc.perform(export(ADMIN, "summary")))
                    .as(fault.getClass().getSimpleName())
                    .hasRootCause(fault);
        }
    }

    @Test
    void theControllerCatchesOnlyTheTwoExceptionsOfTheExport() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/com/rootcause/fixdesk/report/ReportController.java"));

        Matcher caught = Pattern.compile("catch \\((\\w+) \\w+\\)").matcher(source);
        List<String> types = new ArrayList<>();
        while (caught.find()) {
            types.add(caught.group(1));
        }
        assertThat(types).containsExactly("ExportTooLargeException", "InvalidExportException");
        assertThat(RuntimeException.class).isAssignableFrom(InvalidExportException.class);
        assertThat(IllegalArgumentException.class.isAssignableFrom(InvalidExportException.class)).isFalse();
    }

    @Test
    void tooManyTicketsGoBackToTheDashboardWithTheTooLargeNotice() throws Exception {
        when(reportService.export(ADMIN, "tickets", RANGE, IP)).thenThrow(new ExportTooLargeException("many"));

        mvc.perform(export(ADMIN, "tickets"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location",
                        "/reports?from=2026-11-09&to=2026-12-08&notice=export-too-large"));
    }

    @Test
    void refusedDatesGoBackWithoutAnyDateInTheAddress() throws Exception {
        String hostileFrom = "2026-12-08\r\nSet-Cookie: x=1";
        ReportRange refused = ReportFixtures.range(hostileFrom, "<script>");
        when(reportService.range(anyString(), anyString())).thenReturn(refused);
        when(reportService.export(ADMIN, "summary", refused, IP)).thenThrow(new InvalidExportException("range"));

        MvcResult result = mvc.perform(post("/reports/export").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("type", "summary").param("from", hostileFrom).param("to", "<script>"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/reports?notice=export-invalid"))
                .andReturn();

        // Nothing that was typed is in any header of the answer.
        for (String name : result.getResponse().getHeaderNames()) {
            assertThat(result.getResponse().getHeaders(name)).as(name)
                    .noneMatch(value -> value.contains("Set-Cookie") || value.contains("script"));
        }
    }

    @Test
    void onlyTheTypeAndTheTwoDatesAreBoundFromTheExportForm() throws Exception {
        when(reportService.export(ADMIN, "summary", RANGE, IP)).thenReturn(new CsvFile(SUMMARY_FILE, new byte[0]));

        mvc.perform(export(ADMIN, "summary").param("filename", "evil.html").param("actorId", "20")
                        .param("limit", "999999"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + SUMMARY_FILE + "\""));

        verify(reportService).export(ADMIN, "summary", RANGE, IP);
    }

    // ---- rendering: the dashboard ----

    @Test
    void theDashboardShowsTheTotalsTheRatingAndTheHonestFalseAlarmCard() throws Exception {
        String html = dashboardPage();

        assertThat(html).contains("id=\"report-totals\"").contains("id=\"report-rating\"");
        assertThat(element(html, "report-total", "div")).contains("Tickets reported");
        assertThat(html).contains("<div class=\"fs-3 fw-semibold\">17</div>")
                .contains("<div class=\"fs-3 fw-semibold\">3.6</div>").contains("from 5 ratings, out of 5");

        String falseAlarms = html.substring(html.indexOf("id=\"report-false-alarms\""),
                html.indexOf("</div>", html.indexOf("FixDesk does not store")));
        assertThat(falseAlarms).contains("not recorded").contains("False alarms: not recorded yet");
        // No number at all in the card: there is none to show.
        assertThat(falseAlarms).doesNotContainPattern("[0-9]");
    }

    @Test
    void thePageSaysHowTheNumbersAreCounted() throws Exception {
        assertThat(dashboardPage()).contains("Counts are of tickets reported in the range.")
                .contains("a reopened ticket resolved again counts twice.");
    }

    @Test
    void everyChartHasACanvasThatPointsAtItsTable() throws Exception {
        String html = dashboardPage();

        for (String[] chart : new String[][] {{"status", "bar"}, {"priority", "bar"}, {"category", "hbar"},
                {"source", "doughnut"}, {"trend", "line"}}) {
            String canvas = tagWith(html, "id=\"chart-" + chart[0] + "\"");
            assertThat(canvas).as(chart[0]).startsWith("<canvas").contains("data-chart=\"" + chart[1] + "\"")
                    .contains("data-source=\"table-" + chart[0] + "\"").contains("role=\"img\"")
                    .contains("aria-label=\"");
            assertThat(html).as(chart[0]).contains("<table id=\"table-" + chart[0] + "\"");
        }
        // Hidden until the script has drawn them: without JavaScript only the tables show.
        assertThat(count(html, "<div class=\"fixdesk-chart d-none mb-2\">")).isEqualTo(5);
        assertThat(count(html, "<canvas")).isEqualTo(5);
    }

    @Test
    void theTablesCarryTheNumbersForTheChartsAsDataAttributes() throws Exception {
        String html = dashboardPage();

        assertThat(html)
                .contains("<tr data-label=\"Open\" data-value=\"8\" data-colour=\"primary\">")
                .contains("<tr data-label=\"In progress\" data-value=\"0\" data-colour=\"warning\">")
                .contains("<tr data-label=\"Critical\" data-value=\"1\" data-colour=\"danger\">")
                .contains("<tr data-label=\"AI\" data-value=\"0\" data-colour=\"primary\">")
                .contains("<tr data-label=\"Rules\" data-value=\"16\" data-colour=\"info\">")
                // A category has no colour of its own: the attribute is left out and the palette is used.
                .contains("<tr data-label=\"Network\" data-value=\"5\">")
                .contains("<th scope=\"col\" data-series=\"value\">Tickets</th>")
                .contains("The model is not connected yet.");
        assertThat(html).contains("<td>Open</td><td>8</td>").contains("<td>Network</td><td>5</td>");
    }

    @Test
    void theTrendTableHasBothSeriesAndOneRowPerDayFoldedAway() throws Exception {
        String trend = element(dashboardPage(), "report-trend", "section");

        assertThat(trend).contains("<details>").contains("<summary>Show the numbers</summary>")
                .contains("<th scope=\"col\" data-series=\"created\">Created</th>")
                .contains("<th scope=\"col\" data-series=\"resolved\">Resolved</th>")
                .contains("<tr data-label=\"2026-12-08\" data-created=\"7\" data-resolved=\"0\">")
                .contains("<tr data-label=\"2026-12-05\" data-created=\"0\" data-resolved=\"2\">");
        assertThat(count(trend, "<tr data-label=")).isEqualTo(30);
    }

    @Test
    void theStaffTableShowsEachPersonWithTheirBadges() throws Exception {
        String staff = element(dashboardPage(), "table-staff", "table");

        assertThat(staff).contains("<span>Farid</span>").contains("<td>4.0</td>").contains("<span>Kumar</span>")
                .contains("<span class=\"badge text-bg-secondary\">Inactive</span>")
                .contains("<span>Noraini Hassan</span>").contains("<span class=\"badge text-bg-dark\">Admin</span>")
                .contains("<td>No ratings yet</td>").doesNotContain("report-staff-empty");
        // Kumar alone is inactive, and one admin holds tickets.
        assertThat(count(staff, ">Inactive<")).isEqualTo(1);
        assertThat(count(staff, ">Admin<")).isEqualTo(1);
    }

    @Test
    void theExportFormPostsTheValidatedDatesWithTheToken() throws Exception {
        String html = dashboardPage();

        String form = element(html, "report-export-form", "form");
        assertThat(tagWith(html, "id=\"report-export-form\"")).contains("method=\"post\"")
                .contains("action=\"/reports/export\"");
        assertThat(form).contains("<input type=\"hidden\" name=\"_csrf\" value=\"" + TOKEN + "\">")
                .contains("<input type=\"hidden\" name=\"from\" value=\"2026-11-09\">")
                .contains("<input type=\"hidden\" name=\"to\" value=\"2026-12-08\">")
                .contains("<option value=\"summary\">Summary</option>")
                .contains("<option value=\"tickets\">Ticket list</option>")
                .contains("<button type=\"submit\" class=\"btn btn-primary\">Download CSV</button>");
        assertThat(count(form, "<option")).isEqualTo(2);
        assertThat(element(html, "report-export", "section")).contains("PDF (available soon)");
    }

    @Test
    void theDashboardHoldsExactlyTheTwoChartScriptsAfterItsContent() throws Exception {
        String html = dashboardPage();

        // The two of the page, in this order, and the Bootstrap bundle of the layout: three in all.
        assertThat(count(html, "<script")).isEqualTo(3);
        assertThat(count(html, CHART_JS)).isEqualTo(1);
        assertThat(count(html, REPORT_CHARTS)).isEqualTo(1);
        assertThat(count(html, BOOTSTRAP)).isEqualTo(1);
        assertThat(html.indexOf(CHART_JS)).isLessThan(html.indexOf(REPORT_CHARTS))
                .isGreaterThan(html.indexOf("id=\"report-export\""));
        assertThat(html).containsPattern(Pattern.quote(CHART_JS) + "\\s*" + Pattern.quote(REPORT_CHARTS)
                + "\\s*</main>");
        nothingInline(html);
    }

    @Test
    void aCategoryNameWithMarkupIsEscapedInTheCellAndInTheDataAttribute() throws Exception {
        AdminDashboard hostile = withCategory("<b>x</b>");
        when(reportService.adminDashboard(any(), any(), any())).thenReturn(hostile);

        String html = dashboardPage();

        assertThat(html).contains("<tr data-label=\"&lt;b&gt;x&lt;/b&gt;\" data-value=\"3\">")
                .contains("<td>&lt;b&gt;x&lt;/b&gt;</td><td>3</td>")
                .doesNotContain("<b>x</b>");
    }

    @Test
    void textThatWouldCloseAnAttributeOrStartAScriptIsShownAsText() throws Exception {
        String breakout = "\" onmouseover=\"alert(1)";
        String script = "<script>alert(1)</script>";
        AdminDashboard base = ReportFixtures.dashboard();
        AdminDashboard hostile = new AdminDashboard(base.range(), base.total(), base.byStatus(), base.byPriority(),
                List.of(new CountRow(breakout, breakout, 1, "\" onload=\"alert(2)"),
                        new CountRow(script, script, 2, null)),
                base.bySource(), base.trend(),
                List.of(new StaffRow(20, script, "TECHNICIAN", true, 1, 1, 0, null, 0)), base.rating());
        when(reportService.adminDashboard(any(), any(), any())).thenReturn(hostile);

        String html = dashboardPage();

        assertThat(html).doesNotContain(script).doesNotContain(" onmouseover=\"alert(1)")
                .doesNotContain(" onload=\"alert(2)")
                .contains("data-label=\"&quot; onmouseover=&quot;alert(1)\"")
                .contains("data-colour=\"&quot; onload=&quot;alert(2)\"")
                .contains("data-label=\"&lt;script&gt;alert(1)&lt;/script&gt;\"")
                .contains("<span>&lt;script&gt;alert(1)&lt;/script&gt;</span>");
        assertThat(count(html, "<script")).isEqualTo(3);
    }

    @Test
    void withoutTicketsTheDashboardSaysSoAndDrawsNoChartButKeepsTheTables() throws Exception {
        AdminDashboard empty = ReportFixtures.emptyDashboard();
        when(reportService.adminDashboard(any(), any(), any())).thenReturn(empty);

        String html = dashboardPage();

        assertThat(element(html, "report-empty", "p")).contains("No tickets were reported between")
                .contains("<span>2026-11-09</span>").contains("<span>2026-12-08</span>");
        assertThat(html).doesNotContain("<canvas").doesNotContain("fixdesk-chart")
                .contains("<table id=\"table-status\"").contains("<table id=\"table-priority\"")
                .contains("<table id=\"table-category\"").contains("<table id=\"table-source\"")
                .contains("<table id=\"table-trend\"").contains("id=\"table-staff\"")
                .contains("id=\"report-staff-empty\"").contains("There are no technicians yet.")
                .contains("<div class=\"fs-3 fw-semibold\">No ratings yet</div>")
                .contains("id=\"report-export-form\"");
        assertThat(html).contains("<tr data-label=\"Open\" data-value=\"0\" data-colour=\"primary\">");
    }

    @Test
    void resolutionsWithoutReportedTicketsDrawTheDashboardTrendAndShowNoEmptyState() throws Exception {
        // Tickets reported before the range were resolved in it: nothing counted, but a trend to draw.
        AdminDashboard empty = ReportFixtures.emptyDashboard();
        AdminDashboard resolvedOnly = new AdminDashboard(empty.range(), 0, empty.byStatus(), empty.byPriority(),
                empty.byCategory(), empty.bySource(), withResolutions(empty.trend(), 2), empty.staff(),
                empty.rating());
        when(reportService.adminDashboard(any(), any(), any())).thenReturn(resolvedOnly);

        String html = dashboardPage();

        assertThat(html).doesNotContain("report-empty").doesNotContain("No tickets were reported between");
        assertThat(tagWith(html, "id=\"chart-trend\"")).startsWith("<canvas").contains("data-chart=\"line\"")
                .contains("data-source=\"table-trend\"");
        // The trend alone: the four count charts have nothing to draw.
        assertThat(count(html, "<canvas")).isEqualTo(1);
        assertThat(count(html, "<div class=\"fixdesk-chart d-none mb-2\">")).isEqualTo(1);
        assertThat(html).doesNotContain("id=\"chart-status\"").doesNotContain("id=\"chart-priority\"")
                .doesNotContain("id=\"chart-category\"").doesNotContain("id=\"chart-source\"")
                .contains("<table id=\"table-status\"").contains("<table id=\"table-trend\"")
                .contains("<tr data-label=\"2026-12-08\" data-created=\"0\" data-resolved=\"2\">")
                .contains("<div class=\"fs-3 fw-semibold\">0</div>");
    }

    @Test
    void ticketsAndResolutionsDrawEveryDashboardChartAndShowNoEmptyState() throws Exception {
        String html = dashboardPage();

        assertThat(html).doesNotContain("report-empty").contains("id=\"chart-status\"")
                .contains("id=\"chart-trend\"");
        assertThat(count(html, "<canvas")).isEqualTo(5);
    }

    @Test
    void withTicketsThereIsNoEmptyState() throws Exception {
        assertThat(dashboardPage()).doesNotContain("report-empty");
        assertThat(performancePage()).doesNotContain("perf-empty");
    }

    @Test
    void theReportPagesShowNoAddressOfAnybody() throws Exception {
        // IP addresses and emails belong to the audit pages only.
        assertThat(dashboardPage()).doesNotContain(IP).doesNotContainIgnoringCase("ip address").doesNotContain("@");
        assertThat(performancePage()).doesNotContain(IP).doesNotContainIgnoringCase("ip address")
                .doesNotContain("@");
    }

    // ---- rendering: the technician's page ----

    @Test
    void thePerformancePageShowsTheTechniciansOwnTotalsAndTwoCharts() throws Exception {
        String html = performancePage();

        assertThat(element(html, "perf-assigned", "div")).contains("Assigned to me");
        assertThat(element(html, "perf-resolved", "div")).contains("Resolved or closed");
        assertThat(html).contains("<div class=\"fs-3 fw-semibold\">4</div>")
                .contains("<div class=\"fs-3 fw-semibold\">4.0</div>").contains("from 2 ratings, out of 5");
        assertThat(tagWith(html, "id=\"chart-my-status\"")).contains("data-chart=\"bar\"")
                .contains("data-source=\"table-my-status\"");
        assertThat(tagWith(html, "id=\"chart-my-trend\"")).contains("data-chart=\"line\"")
                .contains("data-source=\"table-my-trend\"");
        assertThat(count(html, "<canvas")).isEqualTo(2);
        assertThat(html).contains("<tr data-label=\"Closed\" data-value=\"3\" data-colour=\"success\">");
    }

    @Test
    void theTechniciansTrendHasTheResolvedSeriesOnly() throws Exception {
        String trend = element(performancePage(), "perf-trend", "section");

        assertThat(trend).contains("<th scope=\"col\" data-series=\"resolved\">Resolved</th>")
                .contains("<tr data-label=\"2026-12-05\" data-resolved=\"1\">")
                .doesNotContain("data-series=\"created\"").doesNotContain("data-created").doesNotContain("Created");
        assertThat(count(trend, "<tr data-label=")).isEqualTo(30);
    }

    @Test
    void thePerformancePageNamesNobodyElseAndHasTheSameTwoScripts() throws Exception {
        String html = performancePage();

        // The only name on the page is the one in the header of the layout: the person logged in.
        assertThat(html).doesNotContain("Kumar").doesNotContain("Noraini").doesNotContain("report-staff")
                .doesNotContain("report-export");
        assertThat(count(html, "<script")).isEqualTo(3);
        assertThat(html).containsPattern(Pattern.quote(CHART_JS) + "\\s*" + Pattern.quote(REPORT_CHARTS)
                + "\\s*</main>");
        nothingInline(html);
    }

    @Test
    void withoutTicketsThePerformancePageSaysSoAndDrawsNoChart() throws Exception {
        TechnicianPerformance empty = ReportFixtures.emptyPerformance();
        when(reportService.myPerformance(any(), any(), any())).thenReturn(empty);

        String html = performancePage();

        assertThat(element(html, "perf-empty", "p")).contains("No tickets were assigned to you in this range.");
        assertThat(html).doesNotContain("<canvas").contains("<table id=\"table-my-status\"")
                .contains("<table id=\"table-my-trend\"")
                .contains("<div class=\"fs-3 fw-semibold\">No ratings yet</div>");
    }

    @Test
    void resolutionsWithoutAssignedTicketsDrawTheTechniciansTrendAndShowNoEmptyState() throws Exception {
        // The tickets were reported before the range and resolved in it.
        TechnicianPerformance empty = ReportFixtures.emptyPerformance();
        TechnicianPerformance resolvedOnly = new TechnicianPerformance(empty.range(), 0, empty.byStatus(),
                withResolutions(empty.trend(), 3), empty.rating());
        when(reportService.myPerformance(any(), any(), any())).thenReturn(resolvedOnly);

        String html = performancePage();

        assertThat(html).doesNotContain("perf-empty")
                .doesNotContain("No tickets were assigned to you in this range.");
        assertThat(tagWith(html, "id=\"chart-my-trend\"")).startsWith("<canvas").contains("data-chart=\"line\"")
                .contains("data-source=\"table-my-trend\"");
        // The trend alone: the status chart has nothing to draw.
        assertThat(count(html, "<canvas")).isEqualTo(1);
        assertThat(html).doesNotContain("id=\"chart-my-status\"").contains("<table id=\"table-my-status\"")
                .contains("<tr data-label=\"2026-12-08\" data-resolved=\"3\">");
        // Assigned to me, and resolved or closed of those: both still 0.
        assertThat(count(html, "<div class=\"fs-3 fw-semibold\">0</div>")).isEqualTo(2);
    }

    @Test
    void ticketsAndResolutionsDrawBothOfTheTechniciansChartsAndShowNoEmptyState() throws Exception {
        String html = performancePage();

        assertThat(html).doesNotContain("perf-empty").contains("id=\"chart-my-status\"")
                .contains("id=\"chart-my-trend\"");
        assertThat(count(html, "<canvas")).isEqualTo(2);
    }

    @Test
    void assignedTicketsWithoutAResolutionDrawTheStatusChartOnly() throws Exception {
        TechnicianPerformance base = ReportFixtures.performance();
        TechnicianPerformance noResolution = new TechnicianPerformance(base.range(), base.assigned(),
                base.byStatus(), ReportFixtures.emptyPerformance().trend(), base.rating());
        when(reportService.myPerformance(any(), any(), any())).thenReturn(noResolution);

        String html = performancePage();

        // A trend of zeros is nothing to draw; its numbers stay in the table.
        assertThat(html).doesNotContain("perf-empty").contains("id=\"chart-my-status\"")
                .doesNotContain("id=\"chart-my-trend\"").contains("<table id=\"table-my-trend\"");
        assertThat(count(html, "<canvas")).isEqualTo(1);
    }

    // ---- helpers for rendering ----

    /** The same days, with this many resolutions on the last one. */
    private static List<TrendPoint> withResolutions(List<TrendPoint> trend, long onTheLastDay) {
        List<TrendPoint> points = new ArrayList<>(trend);
        TrendPoint last = points.get(points.size() - 1);
        points.set(points.size() - 1, new TrendPoint(last.day(), last.created(), onTheLastDay));
        return points;
    }

    private static AdminDashboard withCategory(String name) {
        AdminDashboard base = ReportFixtures.dashboard();
        return new AdminDashboard(base.range(), base.total(), base.byStatus(), base.byPriority(),
                List.of(new CountRow(name, name, 3, null)), base.bySource(), base.trend(), base.staff(),
                base.rating());
    }

    /** No code written into the page, no handler attribute, no script URL: every script tag only names a local file. */
    private static void nothingInline(String html) {
        Matcher script = Pattern.compile("<script\\b([^>]*)>(.*?)</script>", Pattern.DOTALL).matcher(html);
        int scripts = 0;
        while (script.find()) {
            scripts++;
            assertThat(script.group(1)).startsWith(" src=\"/").doesNotContain("//");
            assertThat(script.group(2)).as("a script tag with code in it").isEmpty();
        }
        assertThat(scripts).isEqualTo(3);
        assertThat(Pattern.compile("\\son[a-z]+\\s*=", Pattern.CASE_INSENSITIVE).matcher(html).find())
                .as("an inline event handler").isFalse();
        assertThat(html).doesNotContainIgnoringCase("javascript:").doesNotContain("application/json");
    }
}
