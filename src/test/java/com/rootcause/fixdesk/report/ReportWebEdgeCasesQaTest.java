package com.rootcause.fixdesk.report;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Requests through the real interceptors, controller, service and templates with
 * a mocked DAO: hostile input, odd paths and methods, and hostile stored text.
 */
@WebMvcTest(controllers = ReportController.class)
@Import({ReportServiceImpl.class, ReportWebEdgeCasesQaTest.StandingClock.class})
class ReportWebEdgeCasesQaTest {

    @TestConfiguration
    static class StandingClock {
        @Bean
        Clock clock() {
            return ReportFixtures.clock();
        }
    }

    private static final String HOSTILE = "\"><script>alert(1)</script><img src=x onerror=alert(2)>";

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

    private String html(MockHttpServletResponse response) throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    // ---- roles and paths ----

    @Test
    void aTechnicianCannotReachTheExportThroughAPathParameterOrATrailingSlash() throws Exception {
        for (String path : List.of("/reports/export;x=1", "/reports/export/", "/reports/export/x",
                "/reports/./export", "/reports//export")) {
            int code = mvc.perform(post(path).session(session(TECH)).param("_csrf", TOKEN).param("type", "summary"))
                    .andReturn().getResponse().getStatus();
            assertThat(code).as(path).isIn(400, 403, 404);
        }
        verify(reportDao, never()).ticketsForExport(any(), any(), anyInt());
        verify(reportDao, never()).statusCounts(any(), any());
    }

    @Test
    void aUserCannotReachTheReportsInAnyForm() throws Exception {
        for (String path : List.of("/reports", "/reports/", "/reports;x=1", "/reports/export")) {
            int code = mvc.perform(get(path).session(session(USER))).andReturn().getResponse().getStatus();
            assertThat(code).as(path).isIn(403, 404, 405);
        }
        mvc.perform(post("/reports/export").session(session(USER)).param("_csrf", TOKEN).param("type", "summary"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reportDao);
    }

    @Test
    void aWrongOrMissingTokenRefusesTheAdminsExport() throws Exception {
        mvc.perform(post("/reports/export").session(session(ADMIN)).param("_csrf", "wrong").param("type", "summary"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/reports/export").session(session(ADMIN)).param("_csrf", "").param("type", "summary"))
                .andExpect(status().isForbidden());
        verify(reportDao, never()).statusCounts(any(), any());
        verify(auditService, never()).log(anyLong(), eq("REPORT_EXPORTED"), any(), any(), anyString(), any());
    }

    @Test
    void otherMethodsOnTheExportAreNotADownload() throws Exception {
        int code = mvc.perform(put("/reports/export").session(session(ADMIN)).param("_csrf", TOKEN)
                .param("type", "summary")).andReturn().getResponse().getStatus();
        assertThat(code).isNotEqualTo(200);
        verify(auditService, never()).log(anyLong(), eq("REPORT_EXPORTED"), any(), any(), anyString(), any());
    }

    // ---- hostile input ----

    @Test
    void aHostileTypeGoesBackWithTheInvalidNoticeAndNothingOfItInTheAddress() throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/reports/export").session(session(ADMIN))
                        .param("_csrf", TOKEN).param("type", HOSTILE).param("from", "2026-12-01")
                        .param("to", "2026-12-08"))
                .andExpect(status().isSeeOther()).andReturn().getResponse();
        assertThat(response.getHeader("Location"))
                .isEqualTo("/reports?from=2026-12-01&to=2026-12-08&notice=export-invalid");
        verify(auditService, never()).log(anyLong(), eq("REPORT_EXPORTED"), any(), any(), anyString(), any());
    }

    @Test
    void headerInjectionThroughTheDatesNeverReachesTheResponseHeaders() throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/reports/export").session(session(ADMIN))
                        .param("_csrf", TOKEN).param("type", "summary")
                        .param("from", "2026-12-01\r\nSet-Cookie: a=b").param("to", "2026-12-08"))
                .andExpect(status().isSeeOther()).andReturn().getResponse();
        assertThat(response.getHeader("Location")).isEqualTo("/reports?notice=export-invalid");
        assertThat(response.getHeaderNames()).doesNotContain("Set-Cookie");
    }

    @Test
    void spacesAroundTheExportValuesAreTrimmedAndTheFilenameIsClean() throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/reports/export").session(session(ADMIN))
                        .param("_csrf", TOKEN).param("type", "  tickets ").param("from", " 2026-12-01 ")
                        .param("to", " 2026-12-08"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"fixdesk-tickets-2026-12-01-to-2026-12-08.csv\"");
        assertThat(response.getContentType()).isEqualTo("text/csv;charset=UTF-8");
    }

    @Test
    void aHostileNoticeIsIgnoredAndNeverShown() throws Exception {
        String page = html(mvc.perform(get("/reports").session(session(ADMIN)).param("notice", HOSTILE))
                .andExpect(status().isOk()).andReturn().getResponse());
        assertThat(page).doesNotContain("alert(1)").doesNotContain("onerror")
                .doesNotContain("More than 5,000").doesNotContain("could not be made");
    }

    @Test
    void hostileAndHugeDatesAreRefusedWithFixedMessagesAndNeverEchoed() throws Exception {
        String huge = "9".repeat(20_000);
        String page = html(mvc.perform(get("/reports").session(session(ADMIN)).param("from", HOSTILE)
                .param("to", huge)).andExpect(status().isOk()).andReturn().getResponse());
        assertThat(page).contains("id=\"report-range-errors\"").doesNotContain("alert(1)").doesNotContain("99999")
                .contains("value=\"2026-11-09\"").contains("value=\"2026-12-08\"");
        // The export form carries the validated dates, never the typed ones.
        assertThat(page).contains("<input type=\"hidden\" name=\"from\" value=\"2026-11-09\">");
    }

    @Test
    void theTechnicianPageWithHostileDatesShowsTheDefaultRange() throws Exception {
        String page = html(mvc.perform(get("/reports").session(session(TECH)).param("from", "2026-2-3")
                .param("to", "20261208")).andExpect(status().isOk()).andReturn().getResponse());
        assertThat(page).contains("id=\"perf-range-errors\"").doesNotContain("2026-2-3").doesNotContain("20261208")
                .doesNotContain("report-export-form").doesNotContain("table-staff");
        verify(reportDao).myStatusCounts(eq(20L), eq(LocalDateTime.of(2026, 11, 9, 0, 0)),
                eq(LocalDateTime.of(2026, 12, 9, 0, 0)));
    }

    @Test
    void aTechnicianCannotChooseWhoseFiguresAreShown() throws Exception {
        mvc.perform(get("/reports").session(session(TECH)).param("userId", "2").param("assigneeId", "2")
                .param("id", "2").param("actor", "2")).andExpect(status().isOk());
        verify(reportDao).myStatusCounts(eq(20L), any(), any());
        verify(reportDao).myRating(eq(20L), any(), any());
        verify(reportDao).myResolvedPerDay(eq(20L), any(), any(), anyInt());
        verify(reportDao, never()).myStatusCounts(eq(2L), any(), any());
    }

    // ---- hostile stored text ----

    @Test
    void hostileCategoryAndStaffNamesAreEscapedInCellsAndDataAttributes() throws Exception {
        when(reportDao.statusCounts(any(), any())).thenReturn(List.of(new CountRow("OPEN", "OPEN", 1, null)));
        when(reportDao.categoryCounts(any(), any(), anyInt()))
                .thenReturn(List.of(new CountRow(HOSTILE, HOSTILE, 1, null)));
        when(reportDao.staff(any(), any(), anyInt())).thenReturn(List.of(
                new StaffRow(2, HOSTILE, "TECHNICIAN", false, 1, 1, 0, null, 0)));
        String page = html(mvc.perform(get("/reports").session(session(ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse());
        assertThat(page).doesNotContain("<script>alert(1)").doesNotContain("<img src=x")
                .contains("data-label=\"&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;&lt;img src=x onerror=alert(2)&gt;\"")
                .contains("<span>&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;");
        // Exactly the two chart scripts and the layout's own; no third.
        assertThat(page.split("<script", -1).length - 1).isEqualTo(3);
    }

    @Test
    void aDashboardWithoutStaffShowsTheStaffEmptyRowAndNoIpAnywhere() throws Exception {
        String page = html(mvc.perform(get("/reports").session(session(ADMIN)).header("X-Forwarded-For", "6.6.6.6"))
                .andExpect(status().isOk()).andReturn().getResponse());
        assertThat(page).contains("id=\"report-staff-empty\"").contains("id=\"report-empty\"")
                .doesNotContain("6.6.6.6").doesNotContain("127.0.0.1")
                .doesNotContain("class=\"fixdesk-chart");
        assertThat(page).contains("<button type=\"button\" class=\"btn btn-outline-secondary\" disabled>PDF (available soon)</button>");
    }

    @Test
    void theTicketListCsvNeutralisesHostileTitlesAndHoldsNoIp() throws Exception {
        when(reportDao.ticketsForExport(any(), any(), anyInt())).thenReturn(List.of(
                new TicketExportRow(1, LocalDateTime.of(2026, 12, 1, 9, 0), "@SUM(1+1)*cmd|' /C calc'!A0",
                        "-Cat", "+Bld", "\tLoc", "OPEN", "LOW", "RULES", "NONE", "=Name", null, 5)));
        byte[] body = mvc.perform(post("/reports/export").session(session(ADMIN)).param("_csrf", TOKEN)
                .param("type", "tickets")).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String text = new String(body, StandardCharsets.UTF_8);
        assertThat(text).contains("\"'@SUM(1+1)*cmd|' /C calc'!A0\"", "\"'-Cat\"", "\"'+Bld\"", "\"'\tLoc\"",
                "\"'=Name\"").doesNotContain("127.0.0.1");
    }
}
