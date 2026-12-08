package com.rootcause.fixdesk.audit;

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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The audit pages through the real interceptors, controller, service and
 * templates, with only the DAO mocked: hostile filters, the values written back
 * into the form and the paging links, and hostile stored text.
 */
@WebMvcTest(controllers = AuditController.class)
@Import({AuditQueryServiceImpl.class, AuditWebEdgeCasesQaTest.StandingClock.class})
class AuditWebEdgeCasesQaTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

    @TestConfiguration
    static class StandingClock {
        @Bean
        Clock clock() {
            return Clock.fixed(LocalDateTime.of(2026, 12, 8, 12, 0).atZone(ZONE).toInstant(), ZONE);
        }
    }

    private static final String HOSTILE = "\"><script>alert(1)</script>";
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 8, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuditQueryDao dao;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
        when(dao.actors(anyInt())).thenReturn(List.of(new ActorOption(2, "Farid", "TECHNICIAN")));
        when(dao.actions(anyInt())).thenReturn(List.of("LOGIN_SUCCESS"));
    }

    private static List<String> hrefs(String html) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile("id=\"audit-(?:newer|older)\"\\s+[^>]*href=\"([^\"]*)\"").matcher(html);
        while (m.find()) {
            found.add(m.group(1).replace("&amp;", "&"));
        }
        return found;
    }

    private static List<AuditRow> rows(int n) {
        List<AuditRow> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(new AuditRow(1000 - i, AT, null, null, null, "LOGOUT", null, null, null, null));
        }
        return list;
    }

    @Test
    void rejectedFiltersAreNeverWrittenBackAndThePagingLinksCarryTheDefaults() throws Exception {
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(rows(51));
        String html = mvc.perform(get("/audit").session(session(ADMIN))
                        .param("actor", HOSTILE).param("action", "drop table").param("entityType", "<b>")
                        .param("entityId", "-7").param("from", "2026-2-3").param("to", "20261208")
                        .param("page", "0").param("size", "999").param("security", "yes"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("id=\"audit-filter-errors\"").doesNotContain("alert(1)")
                .doesNotContain("drop table").doesNotContain("&lt;b&gt;").doesNotContain("2026-2-3")
                .doesNotContain("20261208").doesNotContain("999").doesNotContain("value=\"-7\"");
        assertThat(html).contains("value=\"2026-11-09\"").contains("value=\"2026-12-08\"")
                .contains("<option value=\"50\" selected=\"selected\">50</option>");
        assertThat(hrefs(html)).containsExactly(
                "/audit?actor=&action=&entityType=&entityId=&from=2026-11-09&to=2026-12-08&size=50&security=&page=2");
        ArgumentCaptor<AuditFilter> filter = ArgumentCaptor.forClass(AuditFilter.class);
        verify(dao).search(filter.capture(), eq(51), eq(0));
        assertThat(filter.getValue().errors()).hasSize(7);
    }

    @Test
    void validFiltersAreWrittenBackAndEncodedInThePagingLinks() throws Exception {
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(rows(26));
        String html = mvc.perform(get("/audit").session(session(ADMIN))
                        .param("actor", "system").param("action", "TICKET_ASSESSED").param("entityType", "TICKET")
                        .param("entityId", "7").param("from", "2026-12-01").param("to", "2026-12-08")
                        .param("page", "3").param("size", "25").param("security", "1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(hrefs(html)).containsExactly(
                "/audit?actor=system&action=TICKET_ASSESSED&entityType=TICKET&entityId=7&from=2026-12-01&to=2026-12-08&size=25&security=1&page=2",
                "/audit?actor=system&action=TICKET_ASSESSED&entityType=TICKET&entityId=7&from=2026-12-01&to=2026-12-08&size=25&security=1&page=4");
        verify(dao).search(any(), eq(26), eq(50));
        // An action filter that is not among the listed ones stays selected.
        assertThat(html).contains("<option value=\"TICKET_ASSESSED\" selected=\"selected\">TICKET_ASSESSED</option>");
    }

    @Test
    void anActorFilterOffTheListIsShownAsAUserNumberAndSelected() throws Exception {
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(List.of());
        String html = mvc.perform(get("/audit").session(session(ADMIN)).param("actor", "999999999999999999"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("<option value=\"999999999999999999\" selected=\"selected\">User #999999999999999999</option>")
                .contains("id=\"audit-empty\"").doesNotContain("id=\"audit-older\"")
                .doesNotContain("id=\"audit-newer\"");
    }

    @Test
    void hostileStoredTextIsEscapedEverywhereOnTheSearchPage() throws Exception {
        when(dao.actors(anyInt())).thenReturn(List.of(new ActorOption(9, HOSTILE, HOSTILE)));
        when(dao.actions(anyInt())).thenReturn(List.of(HOSTILE));
        when(dao.search(any(), anyInt(), anyInt())).thenReturn(List.of(new AuditRow(1, AT, 9L, HOSTILE, HOSTILE,
                HOSTILE, "TICKET", 5L, HOSTILE + "\u202Eevil", HOSTILE)));
        String html = mvc.perform(get("/audit").session(session(ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).doesNotContain("<script>alert(1)").doesNotContain("\"><script")
                .contains("&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;")
                .contains("href=\"/audit/tickets/5\"");
        assertThat(html.split("<script", -1).length - 1).isEqualTo(1);
    }

    @Test
    void ticketHistoryWithEveryOptionalValueMissingRenders() throws Exception {
        when(dao.ticket(7L)).thenReturn(Optional.of(new TicketHeader(7, HOSTILE, "OPEN", "PENDING", AT)));
        when(dao.forTicket(eq(7L), anyInt())).thenReturn(List.of(new AuditRow(1, AT, null, null, null,
                "TICKET_ASSESSED", "TICKET", 7L, null, null)));
        when(dao.decisions(eq(7L), anyInt())).thenReturn(List.of(new DecisionRow(AT, "LOW", 30, HOSTILE, "RULES",
                null, null, null)));
        when(dao.escalations(eq(7L), anyInt())).thenReturn(List.of(new EscalationRow(1, "LIFE_SAFETY", 1, "IN_APP",
                null, AT, null, null)));
        when(dao.aiActions(eq(7L), anyInt())).thenReturn(List.of(new AiActionRow(1, "ASSIGN", "PENDING", null, AT,
                AT.plusMinutes(10), null, null, null)));
        String html = mvc.perform(get("/audit/tickets/7").session(session(ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).doesNotContain("<script>alert(1)").contains("&lt;script&gt;alert(1)&lt;/script&gt;")
                .contains("Not known").contains("Nobody in particular").contains("Not yet").contains("Nobody yet")
                .contains("id=\"audit-ticket-ai-actions\"").doesNotContain("id=\"audit-ticket-ai-actions-empty\"")
                .contains("href=\"/tickets/7\"");
        verifyNoInteractions(auditService);
    }

    @Test
    void oddTicketIdsAreNotFoundOrBadRequestAndNeverAServerError() throws Exception {
        when(dao.ticket(anyLong())).thenReturn(Optional.empty());
        for (String id : List.of("-1", "0", "99999999999999999999", "1.5", "7;x=1", "%20")) {
            int code = mvc.perform(get("/audit/tickets/" + id).session(session(ADMIN)))
                    .andReturn().getResponse().getStatus();
            assertThat(code).as(id).isIn(400, 404);
        }
    }

    @Test
    void aTechnicianIsRefusedBeforeAnIdIsEvenRead() throws Exception {
        for (String path : List.of("/audit/tickets/abc", "/audit/tickets/7", "/audit;x=1", "/audit/")) {
            int code = mvc.perform(get(path).session(session(TECH))).andReturn().getResponse().getStatus();
            assertThat(code).as(path).isIn(403, 404);
        }
        verifyNoInteractions(dao);
    }

    @Test
    void aPostToTheAuditPagesChangesNothing() throws Exception {
        for (String path : List.of("/audit", "/audit/tickets/7")) {
            int code = mvc.perform(post(path).session(session(ADMIN)).param("_csrf", TOKEN))
                    .andReturn().getResponse().getStatus();
            assertThat(code).as(path).isIn(403, 404, 405);
        }
        verify(dao, never()).search(any(), anyInt(), anyInt());
    }

    @Test
    void theDefaultSearchAsksForTheLast30DaysOfTheClock() throws Exception {
        mvc.perform(get("/audit").session(session(ADMIN))).andExpect(status().isOk());
        ArgumentCaptor<AuditFilter> filter = ArgumentCaptor.forClass(AuditFilter.class);
        verify(dao).search(filter.capture(), eq(51), eq(0));
        assertThat(filter.getValue().from()).isEqualTo(LocalDate.of(2026, 11, 9));
        assertThat(filter.getValue().to()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(filter.getValue().errors()).isEmpty();
    }
}
