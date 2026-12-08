package com.rootcause.fixdesk.comment;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The alerts page through MockMvc: real interceptors and templates, mocked EscalationService. */
@WebMvcTest(controllers = AlertController.class)
class AlertControllerTest {

    private static final String IP = "127.0.0.1";
    private static final String EMPTY_STATE = "No urgent alerts.";
    /** Text that would run as markup if a page did not escape it. */
    private static final String HOSTILE = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private EscalationService escalationService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static AlertRow waiting(long escalationId, long ticketId, String level, String contactedName) {
        return new AlertRow(escalationId, ticketId, level, 1, "IN_APP", NINE, contactedName, null, null, "OPEN",
                "Block A", "Block A lift");
    }

    private static AlertRow acknowledged(long escalationId, long ticketId, String byName) {
        return new AlertRow(escalationId, ticketId, "LIFE_SAFETY", 1, "IN_APP", NINE, "Farid Rahman",
                NINE.plusMinutes(2), byName, "IN_PROGRESS", "Block A", "Block A escalator");
    }

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String path) {
        return post(path).session(session(who)).param("_csrf", TOKEN);
    }

    private String page(SessionUser who) throws Exception {
        return mvc.perform(get("/alerts").session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name("comment/alerts"))
                .andReturn().getResponse().getContentAsString();
    }

    private static String sectionOf(String html, String id) {
        int from = html.indexOf("id=\"" + id + "\"");
        assertThat(from).as("the page has " + id).isGreaterThanOrEqualTo(0);
        return html.substring(from, html.indexOf("</section>", from));
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    // ---- roles (RoleGuard, then the service) ----

    @Test
    void aUserCannotOpenTheAlerts() throws Exception {
        mvc.perform(get("/alerts").session(session(USER))).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET /alerts"), anyString());
        verifyNoInteractions(escalationService);
    }

    @Test
    void aUserCannotAcknowledgeAnAlert() throws Exception {
        mvc.perform(postAs(USER, "/alerts/4/ack")).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /alerts/4/ack"),
                anyString());
        verifyNoInteractions(escalationService);
    }

    @Test
    void theServiceRefusingIsThe403PageForTheListAndForTheAcknowledgement() throws Exception {
        // The second lock, behind RoleGuard.
        when(escalationService.alerts(TECH, IP)).thenThrow(new ForbiddenException("Only staff see the alerts"));
        when(escalationService.acknowledge(TECH, 4, IP))
                .thenThrow(new ForbiddenException("Only staff acknowledge alerts"));

        mvc.perform(get("/alerts").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(postAs(TECH, "/alerts/4/ack")).andExpect(status().isForbidden());
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/alerts")).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/alerts/4/ack").param("_csrf", TOKEN)).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(escalationService);
    }

    // ---- the list ----

    @Test
    void aTechnicianAndAnAdminBothGetTheListFromTheService() throws Exception {
        AlertsView view = new AlertsView(List.of(waiting(4, 7, "LIFE_SAFETY", "Farid Rahman")), List.of());
        when(escalationService.alerts(TECH, IP)).thenReturn(view);
        when(escalationService.alerts(ADMIN, IP)).thenReturn(view);

        assertThat(page(TECH)).contains("Ticket #7");
        assertThat(page(ADMIN)).contains("Ticket #7");

        // With the address of the request, for the audit row of a refusal.
        verify(escalationService).alerts(TECH, IP);
        verify(escalationService).alerts(ADMIN, IP);
    }

    @Test
    void aWaitingAlertShowsTheTicketLinkLevelLocationContactTimeAndAnAcknowledgeForm() throws Exception {
        when(escalationService.alerts(TECH, IP)).thenReturn(new AlertsView(List.of(
                waiting(5, 7, "LIFE_SAFETY", "Farid Rahman"),
                waiting(4, 6, "ACCESS_CRITICAL", "Noraini Hassan"),
                waiting(3, 6, "ACCESS_CRITICAL", null)), List.of()));

        String html = page(TECH);
        String waiting = sectionOf(html, "waiting-alerts");

        assertThat(waiting).contains("Waiting for acknowledgement")
                .contains("Ticket").contains("Level").contains("Location").contains("Contacted").contains("Sent")
                .contains("<a href=\"/tickets/7\">Ticket #7</a>")
                .contains("<span class=\"badge text-bg-danger\">Life safety</span>")
                .contains("<td>Block A - Block A lift</td>").contains("<td>Farid Rahman</td>")
                .contains("1 Dec 2026, 09:00")
                .contains("<a href=\"/tickets/6\">Ticket #6</a>")
                .contains("<span class=\"badge text-bg-warning\">Access critical</span>")
                .contains("<td>Noraini Hassan</td>").contains("<td>Nobody on duty</td>");
        // The form carries the id of the escalation row, not of the ticket, and the token.
        assertThat(waiting).contains("action=\"/alerts/5/ack\"").contains("action=\"/alerts/4/ack\"")
                .contains("action=\"/alerts/3/ack\"").doesNotContain("action=\"/alerts/7/ack\"")
                .contains("Acknowledge");
        assertThat(count(waiting, "method=\"post\"")).isEqualTo(3);
        assertThat(count(waiting, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(3);
        // The words carry the meaning, never the stored codes.
        assertThat(html).doesNotContain("LIFE_SAFETY").doesNotContain("ACCESS_CRITICAL").doesNotContain("IN_APP")
                .doesNotContain(EMPTY_STATE).doesNotContain("id=\"recent-alerts\"");
    }

    @Test
    void theRecentAlertsShowWhoAcknowledgedAndWhenAndHaveNoForm() throws Exception {
        when(escalationService.alerts(ADMIN, IP)).thenReturn(new AlertsView(List.of(), List.of(
                acknowledged(2, 7, "Noraini Hassan"),
                new AlertRow(1, 5, "ACCESS_CRITICAL", 1, "IN_APP", NINE.minusHours(1), "Farid Rahman", null, null,
                        "CLOSED", "Block A", "Block A lift"))));

        String html = page(ADMIN);
        String recent = sectionOf(html, "recent-alerts");

        assertThat(recent).contains("Recent").contains("Acknowledged")
                .contains("<a href=\"/tickets/7\">Ticket #7</a>").contains("<span>Noraini Hassan</span>")
                .contains("1 Dec 2026, 09:02").contains("<td>Block A - Block A escalator</td>")
                .contains("<a href=\"/tickets/5\">Ticket #5</a>")
                .contains("Not acknowledged; the ticket is Closed");
        assertThat(recent).doesNotContain("<form").doesNotContain("/ack").doesNotContain("<button");
        assertThat(html).doesNotContain("id=\"waiting-alerts\"").doesNotContain(EMPTY_STATE);
        // The one form is the log-out form of the layout.
        assertThat(count(html, "<form")).isEqualTo(1);
    }

    @Test
    void thePageShowsNoTicketTitleAndNoDescription() throws Exception {
        // A technician may see an alert for a ticket they are not allowed to open.
        when(escalationService.alerts(TECH, IP)).thenReturn(new AlertsView(
                List.of(waiting(5, 7, "LIFE_SAFETY", "Farid Rahman")), List.of(acknowledged(2, 6, "Noraini Hassan"))));

        String html = page(TECH);

        // The row type has nowhere to carry ticket text, and the columns do not offer any.
        assertThat(java.util.Arrays.stream(AlertRow.class.getRecordComponents()).map(c -> c.getName()))
                .doesNotContain("title", "description");
        assertThat(html).doesNotContain("Title").doesNotContain("Description").doesNotContain("Reported by");
    }

    @Test
    void withoutAlertsThePageSaysSoAndShowsNoTable() throws Exception {
        when(escalationService.alerts(TECH, IP)).thenReturn(new AlertsView(List.of(), List.of()));

        String html = page(TECH);

        assertThat(html).contains("<h1 class=\"h3 mb-3\">Alerts</h1>").contains(EMPTY_STATE)
                .doesNotContain("<table").doesNotContain("id=\"waiting-alerts\"")
                .doesNotContain("id=\"recent-alerts\"");
    }

    @Test
    void aNameOrALocationWithMarkupNeverReachesThePageAsMarkup() throws Exception {
        when(escalationService.alerts(ADMIN, IP)).thenReturn(new AlertsView(
                List.of(new AlertRow(5, 7, HOSTILE, 1, "IN_APP", NINE, HOSTILE, null, null, "OPEN", HOSTILE,
                        HOSTILE)),
                List.of(new AlertRow(2, 6, "LIFE_SAFETY", 1, "IN_APP", NINE, "Farid Rahman", NINE, HOSTILE,
                        "RESOLVED", "Block A", "Block A lift"))));

        String html = page(ADMIN);

        assertThat(html).doesNotContain(HOSTILE);
        // Contact, both parts of the location, and who acknowledged; an unknown level is a fixed word.
        assertThat(count(html, HOSTILE_ESCAPED)).isEqualTo(4);
        assertThat(html).contains(">Urgent</span>");
    }

    @Test
    void thePageLoadsNothingFromAnotherSite() throws Exception {
        when(escalationService.alerts(ADMIN, IP)).thenReturn(new AlertsView(
                List.of(waiting(5, 7, "LIFE_SAFETY", "Farid Rahman")), List.of()));

        assertThat(page(ADMIN)).doesNotContain("http://").doesNotContain("https://").doesNotContain("src=\"//");
    }

    // ---- an alert that waits is never hidden ----

    @Test
    void anOldWaitingAlertIsShownWithItsFormAboveAHundredNewerAcknowledgedOnes() throws Exception {
        AlertRow old = new AlertRow(3, 7, "LIFE_SAFETY", 1, "IN_APP", NINE.minusDays(30), "Farid Rahman", null, null,
                "OPEN", "Block A", "Block A escalator");
        List<AlertRow> newer = java.util.stream.LongStream.rangeClosed(1, 100)
                .mapToObj(n -> acknowledged(100 + n, 200 + n, "Noraini Hassan")).toList();
        when(escalationService.alerts(TECH, IP)).thenReturn(new AlertsView(List.of(old), newer, 0));

        String html = page(TECH);
        String waiting = sectionOf(html, "waiting-alerts");

        assertThat(waiting).contains("<a href=\"/tickets/7\">Ticket #7</a>").contains("action=\"/alerts/3/ack\"")
                .contains("1 Nov 2026, 09:00");
        assertThat(count(sectionOf(html, "recent-alerts"), "<a href=\"/tickets/")).isEqualTo(100);
        // The waiting alerts come first on the page.
        assertThat(html.indexOf("id=\"waiting-alerts\"")).isLessThan(html.indexOf("id=\"recent-alerts\""));
        assertThat(html).doesNotContain("id=\"more-waiting-alerts\"");
    }

    @Test
    void whenMoreAlertsWaitThanTheListHoldsThePageSaysHowMany() throws Exception {
        when(escalationService.alerts(ADMIN, IP)).thenReturn(new AlertsView(List.of(
                waiting(5, 7, "LIFE_SAFETY", "Farid Rahman"), waiting(4, 6, "ACCESS_CRITICAL", "Noraini Hassan")),
                List.of(), 12));

        String waiting = sectionOf(page(ADMIN), "waiting-alerts");

        assertThat(waiting).contains("id=\"more-waiting-alerts\"")
                .contains("The <span>2</span> alerts that have waited longest are shown.")
                .contains("<span>12 more alerts are waiting and appear here");
    }

    @Test
    void whenEveryWaitingAlertIsShownThePageHasNoSuchLine() throws Exception {
        when(escalationService.alerts(ADMIN, IP)).thenReturn(new AlertsView(
                List.of(waiting(5, 7, "LIFE_SAFETY", "Farid Rahman")), List.of(), 0));

        assertThat(page(ADMIN)).doesNotContain("more-waiting-alerts").doesNotContain("waiting and appear");
    }

    // ---- acknowledge ----

    @Test
    void anAcknowledgementGoesToTheServiceWithTheSessionUserAndThePathIdAndBackToTheList() throws Exception {
        when(escalationService.acknowledge(TECH, 4, IP)).thenReturn(new AlertAck(7, 2));

        mvc.perform(postAs(TECH, "/alerts/4/ack"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/alerts"))
                .andExpect(flash().attribute("success", "Alert for ticket #7 acknowledged."))
                .andExpect(flash().attribute("error", nullValue()));

        verify(escalationService).acknowledge(TECH, 4, IP);
    }

    @Test
    void anAdminMayAcknowledgeTooAndNothingElseInTheRequestIsUsed() throws Exception {
        when(escalationService.acknowledge(ADMIN, 4, IP)).thenReturn(new AlertAck(6, 1));

        mvc.perform(postAs(ADMIN, "/alerts/4/ack").param("ticketId", "99").param("userId", "20")
                        .param("acknowledgedBy", "20"))
                .andExpect(redirectedUrl("/alerts"))
                .andExpect(flash().attribute("success", "Alert for ticket #6 acknowledged."));

        verify(escalationService).acknowledge(ADMIN, 4, IP);
    }

    @Test
    void aSecondAcknowledgementSaysThatItWasAlreadyAcknowledged() throws Exception {
        when(escalationService.acknowledge(TECH, 4, IP)).thenReturn(new AlertAck(7, 0));

        mvc.perform(postAs(TECH, "/alerts/4/ack"))
                .andExpect(redirectedUrl("/alerts"))
                .andExpect(flash().attribute("success", "This alert was already acknowledged."));
    }

    @Test
    void anUnknownAlertIsThe404Page() throws Exception {
        when(escalationService.acknowledge(TECH, 99, IP)).thenThrow(new NotFoundException("Alert not found"));

        mvc.perform(postAs(TECH, "/alerts/99/ack")).andExpect(status().isNotFound());
    }

    @Test
    void anIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(postAs(TECH, "/alerts/abc/ack")).andExpect(status().isBadRequest());

        verifyNoInteractions(escalationService);
    }

    // ---- CSRF and methods ----

    @Test
    void aPostWithoutTheCsrfTokenIsRefusedBeforeTheServiceIsReached() throws Exception {
        mvc.perform(post("/alerts/4/ack").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(post("/alerts/4/ack").session(session(TECH)).param("_csrf", "wrong-token"))
                .andExpect(status().isForbidden());

        verify(auditService, times(2)).log(eq(TECH.id()), eq("CSRF_REJECTED"), any(), any(), any(), anyString());
        verifyNoInteractions(escalationService);
    }

    @Test
    void nothingIsAcknowledgedByAGet() throws Exception {
        mvc.perform(get("/alerts/4/ack").session(session(TECH))).andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(escalationService);
    }
}
