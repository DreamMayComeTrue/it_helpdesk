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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The queue page through MockMvc: real interceptors and templates, mocked QueueService (AC-6, AC-34). */
@WebMvcTest(controllers = QueueController.class)
class QueueControllerTest {

    /** Text that would run as markup if a page did not escape it. */
    private static final String HOSTILE = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private QueueService queueService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static QueueRowData ticket(long id, String title, String status, String priority, Integer score,
                                       String source, String urgency, Boolean dangerNow, String assigneeName,
                                       String reason) {
        return new QueueRowData(id, title, status, priority, score, source, urgency,
                "LIFE_SAFETY".equals(urgency), dangerNow, NINE, assigneeName == null ? null : 20L, null,
                "Network", "Computer Lab 2", "Block A", assigneeName, reason);
    }

    private static QueueRow row(QueueRowData ticket, int effective, int aging, WaitingColour colour, String waited,
                                boolean unverified, boolean canStart) {
        return new QueueRow(ticket, effective, aging, colour, waited, unverified, canStart);
    }

    private static QueueRow escalator() {
        return row(ticket(7, "Someone is stuck in the escalator", "OPEN", "CRITICAL", 90, "RULES", "LIFE_SAFETY",
                true, null, "Rules: category weight 65, danger words in the text"), 90, 0, WaitingColour.GREEN,
                "3 min", false, true);
    }

    private static QueueRow wifi() {
        return row(ticket(3, "No Wi-Fi in Computer Lab 2", "OPEN", "HIGH", 70, "RULES", "NONE", false, null,
                "Rules: category weight 70"), 73, 3, WaitingColour.AMBER, "3 h 10 min", false, true);
    }

    private static QueueRow pending() {
        return row(ticket(9, "Keyboard is missing keys", "OPEN", "PENDING", null, null, "NONE", null, null, null),
                0, 0, WaitingColour.GREEN, "under 1 min", false, true);
    }

    private static QueueRow inProgress() {
        return row(ticket(5, "Cannot connect to the internet", "IN_PROGRESS", "HIGH", 70, "AI", "NONE", false,
                "Farid", "Several reports from the same lab."), 71, 1, WaitingColour.AMBER, "1 h 5 min", false,
                false);
    }

    private void theQueueIs(SessionUser who, List<QueueRow> waiting, List<QueueRow> inProgress, boolean ranked) {
        when(queueService.queue(who)).thenReturn(new QueueView(waiting, inProgress, ranked, who.isAdmin()));
    }

    private String page(SessionUser who) throws Exception {
        return mvc.perform(get("/triage/queue").session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name("triage/queue"))
                .andReturn().getResponse().getContentAsString();
    }

    /** The part of the page from the element with this id to the end of its section. */
    private static String section(String html, String id) {
        int start = html.indexOf("id=\"" + id + "\"");
        assertThat(start).as("the page has #" + id).isNotNegative();
        int end = html.indexOf("</section>", start);
        return html.substring(start, end < 0 ? html.length() : end);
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
    void aUserCannotOpenTheQueue() throws Exception {
        mvc.perform(get("/triage/queue").session(session(USER))).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET /triage/queue"),
                anyString());
        verifyNoInteractions(queueService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/triage/queue")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(queueService);
    }

    @Test
    void aTechnicianAndAnAdminGetTheQueueTheServiceBuiltForThem() throws Exception {
        theQueueIs(TECH, List.of(), List.of(), false);
        theQueueIs(ADMIN, List.of(), List.of(), false);

        mvc.perform(get("/triage/queue").session(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("queue"));
        mvc.perform(get("/triage/queue").session(session(ADMIN))).andExpect(status().isOk());

        verify(queueService).queue(TECH);
        verify(queueService).queue(ADMIN);
    }

    @Test
    void aRefusalByTheServiceIsThe403Page() throws Exception {
        // The second lock: the service decides again, whatever RoleGuard let through.
        when(queueService.queue(TECH)).thenThrow(new ForbiddenException("Only staff see the queue"));

        mvc.perform(get("/triage/queue").session(session(TECH))).andExpect(status().isForbidden());
    }

    @Test
    void theQueueAnswersToGetOnlyAndTakesNoSortOrFilterFromTheRequest() throws Exception {
        theQueueIs(TECH, List.of(wifi()), List.of(), true);

        mvc.perform(post("/triage/queue").session(session(TECH)).param("_csrf", TOKEN))
                .andExpect(status().isMethodNotAllowed());
        // Parameters are ignored: the service is asked with the session user and nothing else.
        mvc.perform(get("/triage/queue").session(session(TECH)).param("sort", "id; DROP TABLE tickets")
                        .param("assignee", "1"))
                .andExpect(status().isOk());

        verify(queueService).queue(TECH);
    }

    // ---- what a row shows (AC-34) ----

    @Test
    void eachWaitingRowShowsRankColourAsTextTicketPriorityScoreSourceUrgencyAndReason() throws Exception {
        theQueueIs(TECH, List.of(escalator(), wifi()), List.of(), true);

        String html = section(page(TECH), "queue-waiting");

        assertThat(html)
                // the colour is also a word
                .contains(">Green · 3 min</span>")
                .contains(">Amber · 3 h 10 min</span>")
                .contains("text-bg-success").contains("text-bg-warning")
                // the ticket links to its page
                .contains("<a href=\"/tickets/7\">").contains(">#7</span>")
                .contains("Someone is stuck in the escalator")
                .contains("<a href=\"/tickets/3\">").contains("No Wi-Fi in Computer Lab 2")
                .contains("Block A - Computer Lab 2").contains("Network")
                // priority, score with aging, source
                .contains(">Critical</span>").contains(">High</span>")
                .contains("<span>90</span>").contains("<span>73</span>").contains(">+3 aging</small>")
                .contains(">Rules</span>")
                // urgency and reason
                .contains(">Life safety</span>")
                .contains("Rules: category weight 65, danger words in the text")
                .contains("Not assigned");
        assertThat(html).doesNotContain("unverified").doesNotContain("Shown in arrival order");
        assertThat(count(html, "+0 aging")).as("no aging note for a fresh ticket").isZero();
        // Rank 1 is the life-safety ticket, rank 2 the Wi-Fi ticket.
        assertThat(html.indexOf("<td>1</td>")).isLessThan(html.indexOf("/tickets/7"));
        assertThat(html.indexOf("/tickets/7")).isLessThan(html.indexOf("<td>2</td>"));
        assertThat(html.indexOf("<td>2</td>")).isLessThan(html.indexOf("/tickets/3"));
    }

    @Test
    void anUnverifiedLifeSafetyTicketSaysSoInWords() throws Exception {
        QueueRow unverified = row(ticket(11, "Please install MATLAB", "OPEN", "CRITICAL", 90, "RULES", "LIFE_SAFETY",
                false, null, "Rules: category weight 30. Life safety (unverified): the reporter ticked in danger."),
                90, 0, WaitingColour.RED, "2 d 3 h", true, true);
        theQueueIs(TECH, List.of(unverified, wifi()), List.of(), true);

        String html = section(page(TECH), "queue-waiting");

        assertThat(html).contains(">Life safety (unverified)</span>").contains(">Red · 2 d 3 h</span>")
                .contains("text-bg-danger");
    }

    @Test
    void anAccessCriticalTicketAndAnAdminOverrideShowTheirBadges() throws Exception {
        QueueRow lift = row(ticket(6, "Block A lift is not working", "OPEN", "CRITICAL", 80, "ADMIN",
                "ACCESS_CRITICAL", false, "Farid", "Confirmed by phone with the lecturer."), 80, 0,
                WaitingColour.AMBER, "25 min", false, true);
        theQueueIs(ADMIN, List.of(lift, wifi()), List.of(), true);

        String html = section(page(ADMIN), "queue-waiting");

        assertThat(html).contains(">Access critical</span>").contains(">Admin</span>").contains("Farid")
                .contains("Confirmed by phone with the lecturer.");
    }

    @Test
    void aTicketThatIsStillBeingAssessedShowsThatAndNoSourceOrReason() throws Exception {
        theQueueIs(TECH, List.of(pending()), List.of(), false);

        String html = section(page(TECH), "queue-waiting");

        assertThat(html).contains(">Being assessed</span>").contains(">Green · under 1 min</span>")
                .contains("<span>0</span>");
        assertThat(html).doesNotContain(">Rules</span>").doesNotContain(">AI</span>")
                .doesNotContain(">Admin</span>").doesNotContain("text-truncate");
    }

    @Test
    void aReasonAndATitleWithMarkupAreShownAsTextAlsoInsideTheTooltip() throws Exception {
        QueueRow hostile = row(ticket(12, HOSTILE, "OPEN", "MEDIUM", 40, "AI", "NONE", false, HOSTILE, HOSTILE),
                40, 0, WaitingColour.GREEN, "5 min", false, true);
        theQueueIs(ADMIN, List.of(hostile, wifi()), List.of(), true);

        String html = page(ADMIN);

        assertThat(html).doesNotContain(HOSTILE);
        // The title, the reason, the tooltip of the reason and the assignee.
        assertThat(count(html, HOSTILE_ESCAPED)).isEqualTo(4);
        assertThat(html).contains("title=\"" + HOSTILE_ESCAPED + "\"");
    }

    // ---- actions ----

    @Test
    void aTechnicianGetsAStartFormThatPostsToTheStatusRouteWithTheToken() throws Exception {
        theQueueIs(TECH, List.of(escalator(), wifi()), List.of(), true);

        String html = section(page(TECH), "queue-waiting");

        assertThat(html).contains("action=\"/tickets/7/status\" method=\"post\"")
                .contains("action=\"/tickets/3/status\" method=\"post\"")
                .contains("<input type=\"hidden\" name=\"toStatus\" value=\"IN_PROGRESS\">")
                .contains(">Start</button>");
        assertThat(count(html, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(2);
        // Override and assign are for admins.
        assertThat(html).doesNotContain("/override").doesNotContain("/assign").doesNotContain(">Override<");
    }

    @Test
    void aRowTheViewerMayNotStartHasNoStartForm() throws Exception {
        QueueRow notStartable = wifi().withCanStart(false);
        theQueueIs(TECH, List.of(notStartable, escalator()), List.of(), true);

        String html = section(page(TECH), "queue-waiting");

        assertThat(html).doesNotContain("action=\"/tickets/3/status\"").contains("action=\"/tickets/7/status\"");
    }

    @Test
    void anAdminAlsoGetsOverrideAndAssignLinks() throws Exception {
        theQueueIs(ADMIN, List.of(escalator(), wifi()), List.of(inProgress()), true);

        String html = page(ADMIN);
        String waiting = section(html, "queue-waiting");
        String working = section(html, "queue-in-progress");

        assertThat(waiting).contains("href=\"/triage/7/override\"").contains("href=\"/triage/7/assign\"")
                .contains("href=\"/triage/3/override\"").contains("href=\"/triage/3/assign\"")
                .contains("action=\"/tickets/7/status\"");
        // A ticket in progress can still be overridden, and no longer assigned or started.
        assertThat(working).contains("href=\"/triage/5/override\"").doesNotContain("/triage/5/assign")
                .doesNotContain("/tickets/5/status");
    }

    // ---- the score a row shows ----

    @Test
    void aWaitingScoreIsNeverShownAboveOneHundredAndItsAgingNoteStays() throws Exception {
        QueueRow overTheTop = row(ticket(7, "Someone is stuck in the escalator", "OPEN", "CRITICAL", 95, "RULES",
                "LIFE_SAFETY", true, null, "Rules: category weight 65"), 112, 17, WaitingColour.RED, "2 d 3 h",
                false, true);
        QueueRow exactlyFull = row(ticket(8, "Smoke in the server room", "OPEN", "CRITICAL", 100, "RULES",
                "LIFE_SAFETY", true, null, "Rules: category weight 80"), 100, 0, WaitingColour.GREEN, "2 min", false,
                true);
        theQueueIs(TECH, List.of(overTheTop, exactlyFull, wifi()), List.of(), true);

        String html = section(page(TECH), "queue-waiting");

        assertThat(count(html, "<span>100</span>")).isEqualTo(2);
        assertThat(html).doesNotContain("<span>112</span>").contains(">+17 aging</small>")
                // a score below the limit is shown as it is
                .contains("<span>73</span>").contains(">+3 aging</small>");
    }

    @Test
    void aTicketInProgressShowsItsStoredScoreWithoutAgingAndNeverAboveOneHundred() throws Exception {
        // The numbers of the finding: 90 stored and 17 aging points used to be shown as "107 +17 aging".
        QueueRow aged = row(ticket(5, "Cannot connect to the internet", "IN_PROGRESS", "CRITICAL", 90, "AI", "NONE",
                false, "Farid", "Several reports from the same lab."), 107, 17, WaitingColour.RED, "2 d 3 h", false,
                false);
        QueueRow overTheTop = row(ticket(6, "Lift is stuck between floors", "IN_PROGRESS", "CRITICAL", 140, "ADMIN",
                "NONE", false, "Farid", "Set by an admin."), 160, 20, WaitingColour.RED, "3 d", false, false);
        QueueRow stillAssessed = row(ticket(9, "Keyboard is missing keys", "IN_PROGRESS", "PENDING", null, null,
                "NONE", null, "Farid", null), 12, 12, WaitingColour.AMBER, "12 h", false, false);
        theQueueIs(TECH, List.of(), List.of(aged, overTheTop, stillAssessed), false);

        String html = section(page(TECH), "queue-in-progress");

        assertThat(html).contains("<span>90</span>").contains("<span>100</span>").contains("<span>0</span>")
                .doesNotContain("<span>107</span>").doesNotContain("<span>160</span>")
                .doesNotContain("<span>140</span>").doesNotContain("<span>12</span>")
                .doesNotContain("aging");
    }

    @Test
    void noScoreAboveOneHundredIsShownInEitherPart() throws Exception {
        QueueRow waits = row(ticket(7, "Someone is stuck in the escalator", "OPEN", "CRITICAL", 100, "RULES",
                "LIFE_SAFETY", true, null, "Rules: category weight 65"), 120, 20, WaitingColour.RED, "3 d", false,
                true);
        QueueRow started = row(ticket(5, "Cannot connect to the internet", "IN_PROGRESS", "HIGH", 100, "AI", "NONE",
                false, "Farid", "Several reports from the same lab."), 120, 20, WaitingColour.RED, "3 d", false,
                false);
        theQueueIs(ADMIN, List.of(waits), List.of(started), false);

        String html = page(ADMIN);

        assertThat(count(html, "<span>100</span>")).isEqualTo(2);
        assertThat(html).doesNotContain("<span>120</span>");
        // The aging note belongs to the waiting list only.
        assertThat(count(html, ">+20 aging</small>")).isEqualTo(1);
        assertThat(section(html, "queue-in-progress")).doesNotContain("aging");
    }

    // ---- a page that fits a 1366-pixel window ----

    @Test
    void bothTablesAreCompactAndKeepEveryColumn() throws Exception {
        theQueueIs(ADMIN, List.of(escalator(), wifi()), List.of(inProgress()), true);

        String html = page(ADMIN);
        String waiting = section(html, "queue-waiting");
        String started = section(html, "queue-in-progress");

        // Narrow padding and small text, by Bootstrap classes only.
        assertThat(waiting).contains("<table class=\"table table-sm table-hover align-middle small\" id=\"waiting-tickets\">");
        assertThat(started)
                .contains("<table class=\"table table-sm table-hover align-middle small\" id=\"in-progress-tickets\">");
        for (String column : List.of("Rank", "Waiting", "Ticket", "Location", "Category", "Priority", "Score", "Source",
                "Urgency", "Reason", "Assigned to", "Actions")) {
            assertThat(waiting).as(column).contains("<th scope=\"col\">" + column + "</th>");
        }
        for (String column : List.of("Ticket", "Location", "Category", "Priority", "Score", "Source", "Urgency",
                "Reason", "Assigned to", "Actions")) {
            assertThat(started).as(column).contains("<th scope=\"col\">" + column + "</th>");
        }
        // The actions are still in the row: start for whoever may, override and assign for an admin.
        assertThat(waiting).contains(">Start</button>").contains(">Override</a>").contains(">Assign</a>");
    }

    @Test
    void aLongReasonIsOneCutLineWithItsFullTextInTheTooltip() throws Exception {
        String reason = "Rules: category weight 65, danger words in the text, location weight 20, several reports "
                + "from the same location in the last hour, the reporter says somebody is in danger now";
        QueueRow waits = row(ticket(7, "Someone is stuck in the escalator", "OPEN", "CRITICAL", 90, "RULES",
                "LIFE_SAFETY", true, null, reason), 90, 0, WaitingColour.GREEN, "3 min", false, true);
        QueueRow started = row(ticket(5, "Cannot connect to the internet", "IN_PROGRESS", "HIGH", 70, "AI", "NONE",
                false, "Farid", reason), 70, 0, WaitingColour.GREEN, "3 min", false, false);
        theQueueIs(TECH, List.of(waits), List.of(started), false);

        String html = page(TECH);

        // In both tables: one line, cut with an ellipsis, never wider than a tenth of the window.
        String box = "<span class=\"d-inline-block text-truncate align-bottom\" style=\"max-width: min(14rem, 10vw)\"";
        String text = "title=\"" + reason + "\">" + reason + "</span>";
        assertThat(count(html, box)).isEqualTo(2);
        assertThat(count(html, text)).isEqualTo(2);
        assertThat(html).doesNotContain("max-width: 14rem");
    }

    @Test
    void theUrgencyBadgeMayBreakIntoTwoLinesInANarrowColumn() throws Exception {
        QueueRow unverified = row(ticket(7, "Someone is stuck in the escalator", "OPEN", "CRITICAL", 90, "RULES",
                "LIFE_SAFETY", false, null, "Rules: category weight 65"), 90, 0, WaitingColour.GREEN, "3 min", true,
                true);
        theQueueIs(TECH, List.of(unverified), List.of(), false);

        assertThat(page(TECH)).contains("<span class=\"badge text-wrap text-bg-danger\">Life safety (unverified)</span>");
    }

    @Test
    void thePageHasNoScriptNoInlineHandlerAndNoStyleBlock() throws Exception {
        theQueueIs(ADMIN, List.of(escalator(), wifi(), pending()), List.of(inProgress()), true);

        String main = page(ADMIN);
        main = main.substring(main.indexOf("<h1"), main.lastIndexOf("</main>"));

        assertThat(main).doesNotContain("<script").doesNotContain("<style").doesNotContain("onclick=")
                .doesNotContain("onmouseover=").doesNotContain("onload=").doesNotContain("javascript:");
    }

    // ---- in progress ----

    @Test
    void theInProgressTableHasTheSameFactsWithoutAColourOrARank() throws Exception {
        theQueueIs(TECH, List.of(), List.of(inProgress()), false);

        String html = section(page(TECH), "queue-in-progress");

        assertThat(html).contains("<a href=\"/tickets/5\">").contains("Cannot connect to the internet")
                // the stored score alone: aging is a bonus for waiting and is not added once work has started
                .contains(">High</span>").contains("<span>70</span>").doesNotContain("<span>71</span>")
                .doesNotContain("aging")
                .contains(">AI</span>").contains("Several reports from the same lab.").contains("Farid");
        assertThat(html).doesNotContain("Amber ·").doesNotContain("Rank").doesNotContain("Waiting</th>")
                .doesNotContain("<form").doesNotContain("Actions");
    }

    // ---- empty states and the arrival-order note ----

    @Test
    void anEmptyQueueSaysSoInBothParts() throws Exception {
        theQueueIs(TECH, List.of(), List.of(), false);

        String html = page(TECH);

        assertThat(html).contains("Ticket Queue").contains("No tickets are waiting.")
                .contains("You have no tickets in progress.");
        assertThat(html).doesNotContain("id=\"waiting-tickets\"").doesNotContain("id=\"in-progress-tickets\"")
                .doesNotContain("Shown in arrival order");
    }

    @Test
    void anAdminIsToldThatNoTicketIsInProgressAtAll() throws Exception {
        theQueueIs(ADMIN, List.of(), List.of(), false);

        assertThat(page(ADMIN)).contains("No tickets are in progress.")
                .doesNotContain("You have no tickets in progress.");
    }

    @Test
    void withTooFewWaitingTicketsThePageSaysTheyAreInArrivalOrder() throws Exception {
        theQueueIs(TECH, List.of(wifi()), List.of(), false);

        assertThat(page(TECH)).contains("id=\"arrival-order\"").contains("Shown in arrival order.");
    }

    @Test
    void aRankedQueueCarriesNoArrivalOrderNote() throws Exception {
        theQueueIs(TECH, List.of(escalator(), wifi()), List.of(), true);

        assertThat(page(TECH)).doesNotContain("Shown in arrival order");
    }

    @Test
    void thePageLoadsNothingFromAnotherSite() throws Exception {
        theQueueIs(ADMIN, List.of(escalator(), wifi(), pending()), List.of(inProgress()), true);

        String html = page(ADMIN);

        assertThat(html).doesNotContain("http://").doesNotContain("https://").doesNotContain("cdn");
    }
}
