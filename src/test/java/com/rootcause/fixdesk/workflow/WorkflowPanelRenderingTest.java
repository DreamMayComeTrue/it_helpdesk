package com.rootcause.fixdesk.workflow;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketController;
import com.rootcause.fixdesk.ticket.TicketService;
import com.rootcause.fixdesk.ticket.TicketView;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.FlashMap;

/**
 * The ticket page with Module 4's panel on it: the real TicketController, StatusController,
 * WorkflowTicketPanel and templates, with mocked services. Shows which buttons each viewer
 * gets, that notes are escaped, and that a form with errors comes back on the ticket page.
 */
@WebMvcTest(controllers = {TicketController.class, StatusController.class})
@Import(WorkflowTicketPanel.class)
class WorkflowPanelRenderingTest {

    private static final String IP = "127.0.0.1";
    private static final String SCRIPT = "<script>alert(1)</script>";
    private static final String ESCAPED_SCRIPT = "&lt;script&gt;alert(1)&lt;/script&gt;";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private StatusService statusService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static TicketView ticketView(String status) {
        return new TicketView(7, "Projector will not turn on", "The projector shows no light.", status, "PENDING",
                "NONE", "Projector / AV", "Lecture Room 1", "Block A", false, null, "Aina", "Farid", false, true,
                CREATED, CREATED, false, false, false, "07-555 0100");
    }

    /** What the status service decided for the viewer, with nothing else on the panel. */
    private static TicketWorkflowView flags(String status, boolean start, boolean resolve, boolean close,
                                            boolean confirm, boolean reopen, boolean rate) {
        return new TicketWorkflowView(7, status, start, resolve, close, confirm, reopen, rate, null, null, null,
                List.of(), null);
    }

    private void ticketPageFor(SessionUser viewer, String status, TicketWorkflowView panel) {
        when(ticketService.get(viewer, 7, IP)).thenReturn(ticketView(status));
        when(statusService.panel(viewer, 7, IP)).thenReturn(panel);
    }

    private String page(SessionUser viewer) throws Exception {
        return mvc.perform(get("/tickets/7").session(session(viewer)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andReturn().getResponse().getContentAsString();
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    /** The whole opening tag that carries {@code marker}, whatever order its attributes are written in. */
    private static String tagWith(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as("the page has " + marker).isGreaterThanOrEqualTo(0);
        return html.substring(html.lastIndexOf('<', at), html.indexOf('>', at) + 1);
    }

    // ---- the buttons each viewer gets ----

    @Test
    void aTechnicianOnAnOpenTicketGetsStartWorkAndNothingElse() throws Exception {
        ticketPageFor(TECH, "OPEN", flags("OPEN", true, false, false, false, false, false));

        String html = page(TECH);

        assertThat(html).contains("id=\"start-form\"").contains("action=\"/tickets/7/status\"")
                .contains("<input type=\"hidden\" name=\"toStatus\" value=\"IN_PROGRESS\">")
                .contains("Start work")
                .contains("name=\"_csrf\" value=\"" + TOKEN + "\"");
        assertThat(html).doesNotContain("id=\"resolve-panel\"").doesNotContain("id=\"close-panel\"")
                .doesNotContain("/tickets/7/confirm").doesNotContain("/tickets/7/reopen")
                .doesNotContain("/tickets/7/rate").doesNotContain("id=\"known-issue\"");
        verify(statusService).panel(TECH, 7, IP);
    }

    @Test
    void theAssigneeOfATicketInProgressGetsTheResolveFormWithARequiredNote() throws Exception {
        ticketPageFor(TECH, "IN_PROGRESS", flags("IN_PROGRESS", false, true, false, false, false, false));

        String html = page(TECH);

        assertThat(html).contains("id=\"resolve-panel\"")
                .contains("<input type=\"hidden\" name=\"toStatus\" value=\"RESOLVED\">")
                .contains("Mark as resolved");
        assertThat(tagWith(html, "id=\"resolve-note\"")).startsWith("<textarea").contains("maxlength=\"500\"")
                .contains("required").contains("name=\"note\"");
        assertThat(html).doesNotContain("id=\"start-form\"").doesNotContain("id=\"close-panel\"")
                .doesNotContain("is-invalid");
        assertThat(count(html, "action=\"/tickets/7/status\"")).isEqualTo(1);
    }

    @Test
    void anAdminOnAResolvedTicketGetsTheCloseFormWithAnOptionalNote() throws Exception {
        ticketPageFor(ADMIN, "RESOLVED", flags("RESOLVED", false, false, true, false, false, false));

        String html = page(ADMIN);

        assertThat(html).contains("id=\"close-panel\"")
                .contains("<input type=\"hidden\" name=\"toStatus\" value=\"CLOSED\">")
                .contains("Close ticket");
        assertThat(tagWith(html, "id=\"close-note\"")).startsWith("<textarea").contains("name=\"note\"")
                .contains("maxlength=\"500\"").doesNotContain("required");
        assertThat(html).doesNotContain("Confirm the fix").doesNotContain("id=\"resolve-panel\"");
    }

    @Test
    void theReporterOfAResolvedTicketGetsConfirmAndACollapsedReopenForm() throws Exception {
        ticketPageFor(USER, "RESOLVED", flags("RESOLVED", false, false, false, true, true, false));

        String html = page(USER);

        assertThat(html).contains("action=\"/tickets/7/confirm\"").contains("Confirm the fix")
                .contains("Still broken? Reopen")
                .contains("data-bs-toggle=\"collapse\" data-bs-target=\"#reopen-panel\"")
                .contains("class=\"collapse mb-3\" id=\"reopen-panel\"")
                .contains("action=\"/tickets/7/reopen\"");
        assertThat(tagWith(html, "id=\"reopen-reason\"")).startsWith("<textarea").contains("maxlength=\"500\"")
                .contains("required").contains("name=\"reason\"");
        // Confirm and reopen each carry the token, and so does the log-out form of the layout.
        assertThat(count(html, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(3);
        assertThat(html).doesNotContain("/tickets/7/status").doesNotContain("id=\"rate-panel\"");
    }

    @Test
    void theReporterOfAClosedTicketGetsTheRatingFormWithFiveChoices() throws Exception {
        ticketPageFor(USER, "CLOSED", flags("CLOSED", false, false, false, false, false, true));

        String html = page(USER);

        assertThat(html).contains("id=\"rate-panel\"").contains("action=\"/tickets/7/rate\"")
                .contains("Send rating").contains("name=\"comment\"");
        assertThat(count(html, "type=\"radio\"")).isEqualTo(5);
        for (int n = 1; n <= 5; n++) {
            assertThat(tagWith(html, "id=\"rating-" + n + "\"")).startsWith("<input").contains("type=\"radio\"")
                    .contains("name=\"rating\"").contains("value=\"" + n + "\"");
            assertThat(html).contains("<label class=\"form-check-label\" for=\"rating-" + n + "\">" + n + "</label>");
        }
        assertThat(html).doesNotContain("checked").doesNotContain("id=\"rating\"");
    }

    @Test
    void aViewerWithNoActionGetsNoFormFromThePanel() throws Exception {
        ticketPageFor(USER, "IN_PROGRESS", flags("IN_PROGRESS", false, false, false, false, false, false));

        String html = page(USER);

        assertThat(html).contains("id=\"ticket-actions\"").contains("id=\"workflow-actions\"");
        assertThat(html).doesNotContain("/tickets/7/status").doesNotContain("/tickets/7/confirm")
                .doesNotContain("/tickets/7/reopen").doesNotContain("/tickets/7/rate")
                .doesNotContain("Start work").doesNotContain("id=\"resolution\"").doesNotContain("id=\"rating\"");
    }

    // ---- notes, the rating and the known issue ----

    @Test
    void theResolutionNoteIsShownAsTextWithItsLineBreaks() throws Exception {
        ticketPageFor(USER, "RESOLVED", new TicketWorkflowView(7, "RESOLVED", false, false, false, true, true, false,
                null, null, "Replaced the lamp.\n" + SCRIPT, List.of(), null));

        String html = page(USER);

        assertThat(html).contains("id=\"resolution-note\" style=\"white-space: pre-wrap\">Replaced the lamp.\n"
                + ESCAPED_SCRIPT + "</p>");
        assertThat(html).doesNotContain(SCRIPT);
    }

    @Test
    void aRatedTicketShowsTheRatingToItsReporterWithoutTheForm() throws Exception {
        ticketPageFor(USER, "CLOSED", new TicketWorkflowView(7, "CLOSED", false, false, false, false, false, false,
                4, "Quick. " + SCRIPT, "Replaced the lamp.", List.of(), null));

        String html = page(USER);

        assertThat(html).contains("You rated this 4/5").contains("Quick. " + ESCAPED_SCRIPT);
        assertThat(html).doesNotContain(SCRIPT).doesNotContain("id=\"rate-panel\"").doesNotContain("Send rating");
    }

    @Test
    void staffSeeTheRatingAsTheReportersRating() throws Exception {
        ticketPageFor(TECH, "CLOSED", new TicketWorkflowView(7, "CLOSED", false, false, false, false, false, false,
                2, null, "Replaced the lamp.", List.of(), null));

        String html = page(TECH);

        assertThat(html).contains("The reporter rated this 2/5");
        assertThat(html).doesNotContain("You rated this").doesNotContain("id=\"rating-comment\"");
    }

    @Test
    void aReporterWhoseTicketIsLinkedToAnOpenIncidentSeesKnownIssue() throws Exception {
        ticketPageFor(USER, "OPEN", new TicketWorkflowView(7, "OPEN", false, false, false, false, false, false, null,
                null, null, List.of(), new IncidentBadge(3, "Wi-Fi down in Computer Lab 2", "OPEN")));

        String html = page(USER);

        assertThat(html).contains("id=\"known-issue\"").contains("Known issue: staff are working on it.");
        // The incident pages are for staff: a reporter gets no link to one.
        assertThat(html).doesNotContain("/incidents/3").doesNotContain("Wi-Fi down in Computer Lab 2");
    }

    @Test
    void staffGetALinkToTheIncidentWithItsTitleEscaped() throws Exception {
        ticketPageFor(TECH, "OPEN", new TicketWorkflowView(7, "OPEN", true, false, false, false, false, false, null,
                null, null, List.of(), new IncidentBadge(3, "Wi-Fi " + SCRIPT, "OPEN")));

        String html = page(TECH);

        assertThat(html).contains("Known issue: staff are working on it.")
                .contains("<a href=\"/incidents/3\">Incident: Wi-Fi " + ESCAPED_SCRIPT + "</a>");
        assertThat(html).doesNotContain(SCRIPT);
    }

    @Test
    void aTicketOfAResolvedIncidentOrOfNoneShowsNoKnownIssue() throws Exception {
        ticketPageFor(USER, "RESOLVED", new TicketWorkflowView(7, "RESOLVED", false, false, false, true, true, false,
                null, null, "Restarted the access point.", List.of(),
                new IncidentBadge(3, "Wi-Fi down in Computer Lab 2", "RESOLVED")));
        assertThat(page(USER)).doesNotContain("Known issue").doesNotContain("id=\"known-issue\"");

        ticketPageFor(USER, "OPEN", flags("OPEN", false, false, false, false, false, false));
        assertThat(page(USER)).doesNotContain("Known issue");
    }

    // ---- the timeline ----

    @Test
    void theTimelineListsEveryChangeWithLabelsActorTimeAndNoteEscaped() throws Exception {
        List<StatusHistoryEntry> timeline = List.of(
                new StatusHistoryEntry(null, "OPEN", "Aina", null, CREATED),
                new StatusHistoryEntry("OPEN", "IN_PROGRESS", "Farid", null, CREATED.plusMinutes(12)),
                new StatusHistoryEntry("IN_PROGRESS", "RESOLVED", "<b>Farid</b>", "Replaced the lamp.\n" + SCRIPT,
                        CREATED.plusHours(2)));
        ticketPageFor(USER, "RESOLVED", new TicketWorkflowView(7, "RESOLVED", false, false, false, true, true, false,
                null, null, "Replaced the lamp.", timeline, null));

        String html = page(USER);

        assertThat(html).contains("id=\"status-timeline\"")
                .contains(">New → Open</span>")
                .contains(">Open → In progress</span>")
                .contains(">In progress → Resolved</span>")
                .contains("by Aina, 1 Dec 2026, 09:00")
                .contains("by Farid, 1 Dec 2026, 09:12")
                .contains("by &lt;b&gt;Farid&lt;/b&gt;, 1 Dec 2026, 11:00")
                .contains("Replaced the lamp.\n" + ESCAPED_SCRIPT);
        assertThat(count(html, "<li class=\"list-group-item\">")).isEqualTo(3);
        assertThat(html).doesNotContain(SCRIPT).doesNotContain("<b>Farid</b>")
                .doesNotContain("No status changes recorded yet.")
                .doesNotContain("Status history will appear here.");
    }

    @Test
    void aTicketWithoutHistoryRowsSaysSo() throws Exception {
        // The seeded demo tickets have no history rows.
        ticketPageFor(TECH, "OPEN", flags("OPEN", true, false, false, false, false, false));

        String html = page(TECH);

        assertThat(html).contains("id=\"ticket-timeline\"").contains("Status history")
                .contains("No status changes recorded yet.");
        assertThat(html).doesNotContain("id=\"status-timeline\"").doesNotContain("Status history will appear here.");
    }

    // ---- who gets a panel at all ----

    @Test
    void aViewerTheStatusServiceRefusesGetsThe403PageAndNoPanel() throws Exception {
        when(ticketService.get(TECH, 7, IP)).thenReturn(ticketView("IN_PROGRESS"));
        when(statusService.panel(TECH, 7, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/7").session(session(TECH)))
                .andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("workflow-actions"))))
                .andExpect(content().string(not(containsString("Projector will not turn on"))));
    }

    @Test
    void thePanelIsNeverAskedForWhenTheTicketServiceRefusesTheViewer() throws Exception {
        when(ticketService.get(USER, 8, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/8").session(session(USER))).andExpect(status().isForbidden());

        verify(statusService, never()).panel(any(), anyLong(), any());
    }

    @Test
    void thePanelPutsItsViewAndThreeEmptyFormsInTheModel() throws Exception {
        TicketWorkflowView panel = flags("OPEN", true, false, false, false, false, false);
        ticketPageFor(TECH, "OPEN", panel);

        mvc.perform(get("/tickets/7").session(session(TECH)))
                .andExpect(model().attribute("workflowPanel", panel))
                .andExpect(model().attributeExists("statusForm", "reopenForm", "rateForm", "cancelForm"))
                .andExpect(model().attributeDoesNotExist("triagePanel"));
    }

    @Test
    void staffGetALinkBackToTheQueueAndAUserBackToMyTickets() throws Exception {
        ticketPageFor(TECH, "OPEN", flags("OPEN", true, false, false, false, false, false));
        ticketPageFor(USER, "OPEN", flags("OPEN", false, false, false, false, false, false));

        assertThat(page(TECH)).contains("<a href=\"/triage/queue\">Back to the queue</a>")
                .doesNotContain("Back to My Tickets");
        assertThat(page(USER)).contains("Back to My Tickets").doesNotContain("Back to the queue");
    }

    // ---- a form with errors comes back on the ticket page ----

    private String pageAfter(SessionUser viewer, MvcResult posted) throws Exception {
        FlashMap flash = posted.getFlashMap();
        return mvc.perform(get("/tickets/7").session(session(viewer)).flashAttrs(flash))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void aReopenWithoutAReasonComesBackWithTheMessageAndTheFormOpen() throws Exception {
        ticketPageFor(USER, "RESOLVED", flags("RESOLVED", false, false, false, true, true, false));

        MvcResult posted = mvc.perform(post("/tickets/7/reopen").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", "  "))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        String html = pageAfter(USER, posted);

        assertThat(html).contains("Tell us why the problem is not fixed.")
                .contains("class=\"collapse mb-3 show\" id=\"reopen-panel\"");
        assertThat(tagWith(html, "id=\"reopen-reason\"")).contains("is-invalid");
        verify(statusService, never()).reopen(any(), anyLong(), any(), any());
    }

    @Test
    void aReopenReasonThatIsTooShortComesBackWithWhatWasTypedEscaped() throws Exception {
        ticketPageFor(USER, "RESOLVED", flags("RESOLVED", false, false, false, true, true, false));

        MvcResult posted = mvc.perform(post("/tickets/7/reopen").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", "<b>"))
                .andReturn();
        String html = pageAfter(USER, posted);

        assertThat(html).contains("Use 5 to 500 characters.").contains("&lt;b&gt;</textarea>")
                .contains("class=\"collapse mb-3 show\" id=\"reopen-panel\"");
        assertThat(html).doesNotContain("<b></textarea>");
    }

    @Test
    void aResolveWithoutANoteComesBackWithTheMessageNextToTheNote() throws Exception {
        ticketPageFor(TECH, "IN_PROGRESS", flags("IN_PROGRESS", false, true, false, false, false, false));

        MvcResult posted = mvc.perform(post("/tickets/7/status").session(session(TECH)).param("_csrf", TOKEN)
                        .param("toStatus", "RESOLVED").param("note", "ok"))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        String html = pageAfter(TECH, posted);

        assertThat(html).contains("Describe the fix in at least 5 characters.").contains(">ok</textarea>");
        assertThat(tagWith(html, "id=\"resolve-note\"")).contains("is-invalid");
        assertThat(html).doesNotContain("id=\"status-error\"");
        verify(statusService, never()).changeStatus(any(), anyLong(), any(), any(), any());
    }

    @Test
    void aStatusThatIsNotOfferedComesBackAsChooseAValidStatus() throws Exception {
        ticketPageFor(TECH, "OPEN", flags("OPEN", true, false, false, false, false, false));

        MvcResult posted = mvc.perform(post("/tickets/7/status").session(session(TECH)).param("_csrf", TOKEN)
                        .param("toStatus", "CANCELLED"))
                .andReturn();
        String html = pageAfter(TECH, posted);

        assertThat(html).contains("id=\"status-error\"").contains("Choose a valid status.");
        assertThat(html).doesNotContain("CANCELLED\"");
    }

    @Test
    void aRatingThatIsNotANumberComesBackWithTheRatingMessageAndNoChoiceTicked() throws Exception {
        ticketPageFor(USER, "CLOSED", flags("CLOSED", false, false, false, false, false, true));

        MvcResult posted = mvc.perform(post("/tickets/7/rate").session(session(USER)).param("_csrf", TOKEN)
                        .param("rating", "abc").param("comment", "Thanks"))
                .andReturn();
        String html = pageAfter(USER, posted);

        assertThat(html).contains("Choose a rating from 1 to 5.").contains(">Thanks</textarea>");
        assertThat(html).doesNotContain("checked").doesNotContain("abc")
                .doesNotContain("NumberFormatException").doesNotContain("java.lang");
    }

    @Test
    void aRatingOutOfRangeComesBackWithTheSameMessage() throws Exception {
        ticketPageFor(USER, "CLOSED", flags("CLOSED", false, false, false, false, false, true));

        MvcResult posted = mvc.perform(post("/tickets/7/rate").session(session(USER)).param("_csrf", TOKEN)
                        .param("rating", "6"))
                .andReturn();

        assertThat(pageAfter(USER, posted)).contains("Choose a rating from 1 to 5.");
    }

    @Test
    void aCancelFormWithErrorsIsShownAgainWithThePanelStillOnThePage() throws Exception {
        when(ticketService.get(USER, 7, IP)).thenReturn(new TicketView(7, "Projector will not turn on",
                "The projector shows no light.", "OPEN", "PENDING", "NONE", "Projector / AV", "Lecture Room 1",
                "Block A", false, null, "Aina", null, false, true, CREATED, CREATED, true, true, false,
                "07-555 0100"));
        when(statusService.panel(USER, 7, IP)).thenReturn(new TicketWorkflowView(7, "OPEN", false, false, false,
                false, false, false, null, null, null,
                List.of(new StatusHistoryEntry(null, "OPEN", "Aina", null, CREATED)), null));

        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", "x".repeat(501)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andExpect(content().string(containsString("Reason must be at most 500 characters.")))
                .andExpect(content().string(containsString("id=\"workflow-actions\"")))
                .andExpect(content().string(containsString(">New → Open</span>")));

        verify(ticketService, never()).cancel(any(), anyLong(), any(), any());
        verify(statusService).panel(eq(USER), eq(7L), eq(IP));
    }
}
