package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The AI actions page through MockMvc: real interceptors and templates, mocked AiActionService (AC-6, AC-38). */
@WebMvcTest(controllers = AiActionController.class)
class AiActionControllerTest {

    private static final String EMPTY_STATE = "No AI proposals yet. When the AI assistant or the voice agent "
            + "suggests an action, it appears here and nothing changes until a person approves it.";
    /** Text that would run as markup if a page did not escape it. */
    private static final String HOSTILE = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AiActionService aiActionService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static AiActionRow action(long id, long ticketId, String type, String status, String decidedBy) {
        return new AiActionRow(id, ticketId, type, status, NINE, NINE.plusMinutes(10), decidedBy);
    }

    private String page(SessionUser who) throws Exception {
        return mvc.perform(get("/ai-actions").session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name("triage/ai-actions"))
                .andReturn().getResponse().getContentAsString();
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    // ---- roles (RoleGuard) ----

    @Test
    void aUserCannotOpenTheAiActions() throws Exception {
        mvc.perform(get("/ai-actions").session(session(USER))).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET /ai-actions"),
                anyString());
        verifyNoInteractions(aiActionService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/ai-actions")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(aiActionService);
    }

    @Test
    void theServiceRefusingIsThe403Page() throws Exception {
        // The second lock, behind RoleGuard.
        when(aiActionService.visibleTo(TECH)).thenThrow(new ForbiddenException("Only staff see the AI actions"));

        mvc.perform(get("/ai-actions").session(session(TECH))).andExpect(status().isForbidden());
    }

    @Test
    void aTechnicianAndAnAdminEachGetTheListTheServiceBuiltForThem() throws Exception {
        when(aiActionService.visibleTo(TECH)).thenReturn(List.of(action(4, 14, "ACCEPT", "PENDING", null)));
        when(aiActionService.visibleTo(ADMIN)).thenReturn(List.of(action(4, 14, "ACCEPT", "PENDING", null),
                action(3, 13, "ASSIGN", "EXECUTED", "Admin")));

        String technician = page(TECH);
        String admin = page(ADMIN);

        assertThat(technician).contains("Ticket #14").doesNotContain("Ticket #13");
        assertThat(admin).contains("Ticket #14").contains("Ticket #13");
        verify(aiActionService).visibleTo(TECH);
        verify(aiActionService).visibleTo(ADMIN);
    }

    // ---- the page is read only ----

    @ParameterizedTest
    @ValueSource(strings = {"/ai-actions", "/ai-actions/4/approve", "/ai-actions/4/reject"})
    void nothingCanBePostedToTheAiActions(String path) throws Exception {
        int status = mvc.perform(post(path).session(session(ADMIN)).param("_csrf", TOKEN))
                .andReturn().getResponse().getStatus();

        // No handler approves, rejects or runs anything: 405 on the page itself, 404 below it.
        assertThat(status).isIn(404, 405);
        verifyNoInteractions(aiActionService);
    }

    @Test
    void thePageHasNoFormOfItsOwnAndNoButton() throws Exception {
        when(aiActionService.visibleTo(ADMIN)).thenReturn(List.of(action(4, 14, "ACCEPT", "PENDING", null)));

        String html = page(ADMIN);
        String table = html.substring(html.indexOf("id=\"ai-actions\""), html.indexOf("</table>"));

        // The one form is the logout form of the layout.
        assertThat(count(html, "<form")).isEqualTo(1);
        assertThat(table).doesNotContain("<button").doesNotContain("<form").doesNotContain("approve")
                .doesNotContain("reject");
    }

    // ---- the empty state ----

    @Test
    void withoutProposalsThePageSaysSoAndShowsNoTable() throws Exception {
        when(aiActionService.visibleTo(TECH)).thenReturn(List.of());

        String html = page(TECH);

        assertThat(html).contains("AI Actions").contains(EMPTY_STATE).doesNotContain("id=\"ai-actions\"")
                .doesNotContain("<table");
    }

    // ---- rows ----

    @Test
    void aRowShowsTheNumberTheTicketLinkTheLabelsTheTimesAndWhoDecided() throws Exception {
        when(aiActionService.visibleTo(ADMIN)).thenReturn(List.of(
                action(4, 14, "LINK_INCIDENT", "PENDING", null),
                action(3, 13, "ASSIGN", "EXECUTED", "Farid Rahman"),
                action(2, 12, "ADD_NOTE", "EXPIRED", null),
                action(1, 11, "ACKNOWLEDGE", "REJECTED", "Tan Mei Ling")));

        String html = page(ADMIN);
        String table = html.substring(html.indexOf("id=\"ai-actions\""), html.indexOf("</table>"));

        assertThat(table).contains("No.").contains("Ticket").contains("Proposed action").contains("Status")
                .contains("Proposed").contains("Expires").contains("Decided by")
                .contains("<td>4</td>").contains("<a href=\"/tickets/14\">Ticket #14</a>")
                .contains("<td>Link to an incident</td>").contains(">Waiting for approval</span>")
                .contains("1 Dec 2026, 09:00").contains("1 Dec 2026, 09:10").contains("<td>Nobody yet</td>")
                .contains("<a href=\"/tickets/13\">Ticket #13</a>").contains("<td>Assign the ticket</td>")
                .contains(">Done</span>").contains("<td>Farid Rahman</td>")
                .contains("<td>Add a note</td>").contains(">Expired</span>")
                .contains("<td>Acknowledge the alert</td>").contains(">Rejected</span>")
                .contains("<td>Tan Mei Ling</td>");
        // Newest first, as the service returned them.
        assertThat(table.indexOf("Ticket #14")).isLessThan(table.indexOf("Ticket #13"));
        assertThat(table.indexOf("Ticket #13")).isLessThan(table.indexOf("Ticket #12"));
        assertThat(html).doesNotContain(EMPTY_STATE).doesNotContain("id=\"no-ai-actions\"");
        // The words carry the meaning, never the stored codes.
        assertThat(table).doesNotContain("LINK_INCIDENT").doesNotContain("EXECUTED").doesNotContain("PENDING");
    }

    @Test
    void aNameOrATypeWithMarkupNeverReachesThePageAsMarkup() throws Exception {
        when(aiActionService.visibleTo(ADMIN)).thenReturn(List.of(action(4, 14, HOSTILE, HOSTILE, HOSTILE)));

        String html = page(ADMIN);

        assertThat(html).doesNotContain(HOSTILE);
        // The name is escaped; an unknown type and an unknown status are replaced by a fixed word.
        assertThat(count(html, HOSTILE_ESCAPED)).isEqualTo(1);
        assertThat(html).contains("<td>Other</td>").contains(">Unknown</span>");
    }

    @Test
    void thePageLoadsNothingFromAnotherSite() throws Exception {
        when(aiActionService.visibleTo(ADMIN)).thenReturn(List.of(action(4, 14, "ACCEPT", "PENDING", null)));

        assertThat(page(ADMIN)).doesNotContain("http://").doesNotContain("https://").doesNotContain("src=\"//");
    }
}
