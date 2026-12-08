package com.rootcause.fixdesk.report;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * A request all the way down to the DAO: the real interceptors, controller,
 * service and templates, with only the database mocked and the clock standing
 * still on 8 December 2026. What a request carries decides nothing but the dates
 * and the export type, and both are checked before the DAO is asked anything.
 */
@WebMvcTest(controllers = ReportController.class)
@Import({ReportServiceImpl.class, ReportFlowTest.StandingClock.class})
class ReportFlowTest {

    @TestConfiguration
    static class StandingClock {

        @Bean
        Clock clock() {
            return ReportFixtures.clock();
        }
    }

    private static final String IP = "127.0.0.1";
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 9, 0, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 12, 9, 0, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ReportDao reportDao;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    private static CountRow counted(String key, long count) {
        return new CountRow(key, key, count, null);
    }

    private static MockHttpServletRequestBuilder export(String type, String from, String to) {
        return post("/reports/export").session(session(ADMIN)).param("_csrf", TOKEN).param("type", type)
                .param("from", from).param("to", to);
    }

    private static List<String> lines(byte[] body) {
        assertThat(Arrays.copyOf(body, 3)).as("byte order mark").containsExactly(0xEF, 0xBB, 0xBF);
        return Arrays.asList(new String(body, 3, body.length - 3, StandardCharsets.UTF_8).split("\r\n"));
    }

    // ---- the pages ----

    @Test
    void theDashboardShowsTheCountsOfTheDatabaseForTheLast30Days() throws Exception {
        when(reportDao.statusCounts(START, END)).thenReturn(List.of(counted("OPEN", 8), counted("RESOLVED", 2),
                counted("CLOSED", 6), counted("CANCELLED", 1)));
        when(reportDao.sourceCounts(START, END)).thenReturn(List.of(counted("RULES", 16), counted("ADMIN", 1)));
        when(reportDao.categoryCounts(START, END, 50)).thenReturn(List.of(counted("Network", 5)));
        when(reportDao.staff(START, END, 200)).thenReturn(List.of(
                new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 0, 4, 4.0, 2)));
        when(reportDao.rating(START, END)).thenReturn(new RatingSummary(3.6, 5));

        String html = mvc.perform(get("/reports").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("report/dashboard"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<div class=\"fs-3 fw-semibold\">17</div>")
                .contains("<div class=\"fs-3 fw-semibold\">3.6</div>")
                .contains("<tr data-label=\"Open\" data-value=\"8\" data-colour=\"primary\">")
                .contains("<tr data-label=\"In progress\" data-value=\"0\" data-colour=\"warning\">")
                .contains("<tr data-label=\"Resolved\" data-value=\"2\" data-colour=\"info\">")
                .contains("<tr data-label=\"Closed\" data-value=\"6\" data-colour=\"success\">")
                .contains("<tr data-label=\"Cancelled\" data-value=\"1\" data-colour=\"secondary\">")
                // No model is connected: AI is shown, as 0.
                .contains("<tr data-label=\"AI\" data-value=\"0\" data-colour=\"primary\">")
                .contains("<tr data-label=\"Rules\" data-value=\"16\" data-colour=\"info\">")
                .contains("<tr data-label=\"Admin\" data-value=\"1\" data-colour=\"warning\">")
                .contains("<tr data-label=\"Network\" data-value=\"5\">")
                .contains("<span>Farid</span>")
                .contains("value=\"2026-11-09\"").contains("value=\"2026-12-08\"");
        // The page only read.
        verifyNoInteractions(auditService);
    }

    @Test
    void aStartAfterTheEndGivesAMessageAndTheDefaultRangeIsWhatTheDatabaseIsAskedFor() throws Exception {
        String html = mvc.perform(get("/reports").session(session(ADMIN)).param("from", "2026-12-08")
                        .param("to", "2026-12-07"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("id=\"report-range-errors\"")
                .contains("<li>The start date cannot be after the end date.</li>");
        verify(reportDao).statusCounts(START, END);
        verify(reportDao).createdPerDay(START, END, 400);
    }

    @Test
    void datesThatAreNoDatesNeverReachTheDatabase() throws Exception {
        for (String[] dates : new String[][] {
                {"2026-13-01", "2026-12-08"}, {"2019-12-31", "2020-06-30"}, {"2026-12-01", "2026-12-09"},
                {"2025-12-07", "2026-12-08"}, {"' OR 1=1 --", "2026-12-08"}, {"2026-12-01", "<script>"}}) {
            mvc.perform(get("/reports").session(session(ADMIN)).param("from", dates[0]).param("to", dates[1]))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("report-range-errors")))
                    .andExpect(content().string(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("OR 1=1"))));
        }

        // Six requests, six times the default range and never another one.
        verify(reportDao, org.mockito.Mockito.times(6)).statusCounts(START, END);
        verify(reportDao, org.mockito.Mockito.times(6)).statusCounts(any(), any());
    }

    @Test
    void aTechnicianSeesOnlyTheirOwnFiguresWhateverTheRequestCarries() throws Exception {
        when(reportDao.myStatusCounts(TECH.id(), START, END)).thenReturn(List.of(counted("CLOSED", 3),
                counted("RESOLVED", 1)));
        when(reportDao.myRating(TECH.id(), START, END)).thenReturn(new RatingSummary(4.0, 2));

        String html = mvc.perform(get("/reports").session(session(TECH)).param("assigneeId", "1")
                        .param("userId", "21").param("id", "1").param("technician", "21").param("actor", "1"))
                .andExpect(status().isOk())
                .andExpect(view().name("report/performance"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<div class=\"fs-3 fw-semibold\">4</div>")
                .contains("<div class=\"fs-3 fw-semibold\">4.0</div>");
        // The id of the session user in all three queries, and no query that reads everybody's tickets.
        verify(reportDao).myStatusCounts(TECH.id(), START, END);
        verify(reportDao).myResolvedPerDay(TECH.id(), START, END, 400);
        verify(reportDao).myRating(TECH.id(), START, END);
        verifyNoMoreInteractions(reportDao);
        verifyNoInteractions(auditService);
    }

    // ---- the download ----

    @Test
    void theSummaryDownloadHoldsTheFiguresAndIsAudited() throws Exception {
        when(reportDao.statusCounts(START, END)).thenReturn(List.of(counted("OPEN", 8)));
        when(reportDao.rating(START, END)).thenReturn(new RatingSummary(3.6, 5));

        byte[] body = mvc.perform(export("summary", "2026-11-09", "2026-12-08"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"fixdesk-summary-2026-11-09-to-2026-12-08.csv\""))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(lines(body)).startsWith("\"section\",\"label\",\"value\"", "\"Status\",\"Open\",\"8\"")
                .contains("\"Source\",\"AI\",\"0\"", "\"Rating\",\"average\",\"3.6\"", "\"Rating\",\"count\",\"5\"",
                        "\"False alarms\",\"count\",\"not recorded\"")
                .endsWith("\"Range\",\"from\",\"2026-11-09\"", "\"Range\",\"to\",\"2026-12-08\"");
        verify(auditService).log(ADMIN.id(), "REPORT_EXPORTED", null, null,
                "type=summary from=2026-11-09 to=2026-12-08 rows=19", IP);
    }

    @Test
    void theTicketListDownloadNeutralisesAFormulaAndCarriesNoAddress() throws Exception {
        when(reportDao.ticketsForExport(START, END, 5001)).thenReturn(List.of(new TicketExportRow(8,
                LocalDateTime.of(2026, 12, 8, 9, 0), "=HYPERLINK(\"http://example.invalid\",\"Click\")", "Network",
                "Block A", "Computer Lab 1", "OPEN", "HIGH", "RULES", "NONE", null, null, null)));

        byte[] body = mvc.perform(export("tickets", "2026-11-09", "2026-12-08"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"fixdesk-tickets-2026-11-09-to-2026-12-08.csv\""))
                .andReturn().getResponse().getContentAsByteArray();

        List<String> lines = lines(body);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).startsWith("\"8\",\"2026-12-08 09:00\",\"'=HYPERLINK(")
                .doesNotContain(",\"=");
        // The address of the admin who downloads goes to the audit row, never into the file.
        assertThat(String.join("\n", lines)).doesNotContain(IP).doesNotContain("@");
        verify(auditService).log(ADMIN.id(), "REPORT_EXPORTED", null, null,
                "type=tickets from=2026-11-09 to=2026-12-08 rows=1", IP);
    }

    @Test
    void anUnknownTypeGoesBackWithTheInvalidNoticeAndNothingIsReadOrAudited() throws Exception {
        mvc.perform(export("pdf", "2026-11-09", "2026-12-08"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/reports?from=2026-11-09&to=2026-12-08&notice=export-invalid"));

        verifyNoInteractions(reportDao, auditService);
    }

    @Test
    void refusedDatesGoBackWithTheInvalidNoticeAndNoDates() throws Exception {
        for (String[] dates : new String[][] {{"2026-12-08", "2026-12-07"}, {"2026-12-01", "2026-12-09"},
                {"x", "2026-12-08"}, {"2025-12-07", "2026-12-08"}}) {
            mvc.perform(export("tickets", dates[0], dates[1]))
                    .andExpect(status().isSeeOther())
                    .andExpect(header().string("Location", "/reports?notice=export-invalid"));
        }

        // Never the default range in place of the dates that were asked for.
        verifyNoInteractions(reportDao, auditService);
    }

    @Test
    void moreThan5000TicketsGoBackWithTheTooLargeNoticeAndNoAuditRow() throws Exception {
        TicketExportRow row = new TicketExportRow(1, LocalDateTime.of(2026, 12, 1, 9, 0), "Same", "Network",
                "Block A", "Lab", "OPEN", "LOW", "RULES", "NONE", null, null, null);
        when(reportDao.ticketsForExport(START, END, 5001)).thenReturn(Collections.nCopies(5001, row));

        mvc.perform(export("tickets", "2026-11-09", "2026-12-08"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location",
                        "/reports?from=2026-11-09&to=2026-12-08&notice=export-too-large"))
                .andExpect(header().doesNotExist("Content-Disposition"));

        verify(auditService, never()).log(any(), eq("REPORT_EXPORTED"), any(), any(), any(), any());
    }

    @Test
    void aTechniciansExportNeverReachesTheServiceOrTheDatabase() throws Exception {
        mvc.perform(post("/reports/export").session(session(TECH)).param("_csrf", TOKEN).param("type", "tickets"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(reportDao);
        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /reports/export"),
                eq(IP));
        verify(auditService, never()).log(any(), eq("REPORT_EXPORTED"), any(), any(), any(), any());
    }

    @Test
    void withoutTheTokenNothingIsExportedOrRead() throws Exception {
        mvc.perform(post("/reports/export").session(session(ADMIN)).param("type", "tickets"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(reportDao);
        verify(auditService, never()).log(any(), eq("REPORT_EXPORTED"), any(), any(), any(), any());
    }
}
