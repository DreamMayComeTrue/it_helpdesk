package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketController;
import com.rootcause.fixdesk.ticket.TicketService;
import com.rootcause.fixdesk.ticket.TicketView;
import com.rootcause.fixdesk.user.UserService;
import com.rootcause.fixdesk.workflow.StatusService;
import com.rootcause.fixdesk.workflow.TicketWorkflowView;
import com.rootcause.fixdesk.workflow.WorkflowTicketPanel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The ticket page with Module 3's card on it (AC-39): the real TicketController, both
 * panels and the real templates, with mocked services. Staff get the assessment card,
 * the reporter gets none, and every text on the card is escaped.
 */
@WebMvcTest(controllers = TicketController.class)
@Import({WorkflowTicketPanel.class, TriageTicketPanel.class})
class TriagePanelRenderingTest {

    private static final String IP = "127.0.0.1";
    /** Text that would run as markup if a page did not escape it. */
    private static final String HOSTILE = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private StatusService statusService;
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

    private void theTicketPageOpensFor(SessionUser viewer) {
        when(ticketService.get(viewer, 7, IP)).thenReturn(new TicketView(7, "Projector will not turn on",
                "The projector shows no light.", "OPEN", "HIGH", "NONE", "Projector / AV", "Lecture Room 1",
                "Block A", false, null, "Aina", "Farid", false, true, CREATED, CREATED, false, false, false,
                "07-555 0100"));
        when(statusService.panel(viewer, 7, IP)).thenReturn(new TicketWorkflowView(7, "OPEN", false, false, false,
                false, false, false, null, null, null, List.of(), null));
    }

    private void theAssessmentIs(SessionUser viewer, AssessmentView view) {
        when(queueService.assessmentFor(viewer, 7, IP)).thenReturn(Optional.of(view));
    }

    private static AiDecision decision(long id, String priority, int score, String source, String reason,
                                       int hoursAgo) {
        return new AiDecision(id, priority, score, reason, false, false, source, null, CREATED.minusHours(hoursAgo));
    }

    private static AssessmentView rulesHigh() {
        return new AssessmentView("HIGH", 60, "RULES", "Rules: category weight 60", "NONE", false,
                List.of(decision(9, "HIGH", 60, "RULES", "Rules: category weight 60", 0)));
    }

    private String page(SessionUser viewer) throws Exception {
        return mvc.perform(get("/tickets/7").session(session(viewer)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andReturn().getResponse().getContentAsString();
    }

    /** The assessment section of the ticket page. */
    private static String card(String html) {
        int start = html.indexOf("id=\"ticket-assessment\"");
        assertThat(start).as("the page has the assessment section").isNotNegative();
        return html.substring(start, html.indexOf("</section>", start));
    }

    /** The element with this id, up to the next definition term or the end of the list. */
    private static String field(String card, String id) {
        int start = card.indexOf("id=\"" + id + "\"");
        assertThat(start).as("the card has #" + id).isNotNegative();
        int end = card.indexOf("</dd>", start);
        return card.substring(start, end < 0 ? card.length() : end);
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    // ---- who gets the card ----

    @Test
    void aTechnicianGetsTheCardWithPriorityScoreSourceUrgencyAndReason() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, rulesHigh());

        String card = card(page(TECH));

        assertThat(card).contains("id=\"assessment-card\"").contains("Assessment")
                .doesNotContain("id=\"assessment-pending\"");
        assertThat(field(card, "assessment-priority")).contains(">High</span>");
        assertThat(field(card, "assessment-score")).contains("<span>60</span>").contains("without aging");
        assertThat(field(card, "assessment-source")).contains(">Rules</span>");
        assertThat(field(card, "assessment-urgency")).contains("<span>None</span>").doesNotContain("Life safety")
                .doesNotContain("Verified").doesNotContain("Unverified");
        assertThat(field(card, "assessment-reason")).contains(">Rules: category weight 60");
        verify(queueService).assessmentFor(TECH, 7, IP);
    }

    @Test
    void anAdminGetsTheCardToo() throws Exception {
        theTicketPageOpensFor(ADMIN);
        theAssessmentIs(ADMIN, new AssessmentView("LOW", 0, "ADMIN", "Wrong room, nobody is affected.", "NONE",
                false, List.of(decision(12, "LOW", 0, "ADMIN", "Wrong room, nobody is affected.", 0))));

        String card = card(page(ADMIN));

        assertThat(field(card, "assessment-priority")).contains(">Low</span>");
        assertThat(field(card, "assessment-score")).contains("<span>0</span>");
        assertThat(field(card, "assessment-source")).contains(">Admin</span>");
        assertThat(field(card, "assessment-reason")).contains(">Wrong room, nobody is affected.");
    }

    @Test
    void theReporterGetsNoCardAndNoAttribute() throws Exception {
        theTicketPageOpensFor(USER);
        when(queueService.assessmentFor(USER, 7, IP)).thenReturn(Optional.empty());

        String html = mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("triagePanel"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("id=\"ticket-assessment\"").doesNotContain("id=\"assessment-card\"")
                .doesNotContain("Rules: category weight").doesNotContain("without aging")
                // The priority badge of the ticket page itself stays.
                .contains(">High</span>");
    }

    @Test
    void theViewOfTheServiceIsTheModelAttribute() throws Exception {
        AssessmentView view = rulesHigh();
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, view);

        mvc.perform(get("/tickets/7").session(session(TECH)))
                .andExpect(model().attribute("triagePanel", view))
                .andExpect(model().attributeExists("workflowPanel"));
    }

    @Test
    void whenTheAssessmentServiceRefusesTheViewerThePageIsThe403Page() throws Exception {
        theTicketPageOpensFor(TECH);
        when(queueService.assessmentFor(TECH, 7, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/7").session(session(TECH))).andExpect(status().isForbidden());
    }

    @Test
    void theCardIsNeverAskedForWhenTheTicketServiceRefusesTheViewer() throws Exception {
        when(ticketService.get(TECH, 8, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/8").session(session(TECH))).andExpect(status().isForbidden());

        verify(queueService, never()).assessmentFor(any(), anyLong(), any());
    }

    // ---- urgency ----

    @Test
    void aVerifiedLifeSafetyTicketSaysVerified() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, new AssessmentView("CRITICAL", 90, "RULES",
                "Rules: category weight 65, danger words in the text", "LIFE_SAFETY", false, List.of()));

        String urgency = field(card(page(TECH)), "assessment-urgency");

        assertThat(urgency).contains(">Life safety</span>").contains("Verified: the reporter ticked")
                .doesNotContain("unverified").doesNotContain("Unverified").doesNotContain("<span>None</span>");
    }

    @Test
    void anUnverifiedLifeSafetyTicketSaysUnverifiedInWords() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, new AssessmentView("CRITICAL", 90, "RULES", "Rules: category weight 30",
                "LIFE_SAFETY", true, List.of()));

        String urgency = field(card(page(TECH)), "assessment-urgency");

        assertThat(urgency).contains(">Life safety (unverified)</span>").contains("Unverified: the reporter ticked")
                .doesNotContain("Verified:");
    }

    @Test
    void anAccessCriticalTicketSaysSoWithoutAVerifiedLine() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, new AssessmentView("CRITICAL", 85, "RULES", "Rules: category weight 65",
                "ACCESS_CRITICAL", false, List.of()));

        String urgency = field(card(page(TECH)), "assessment-urgency");

        assertThat(urgency).contains(">Access critical</span>").doesNotContain("erified")
                .doesNotContain("<span>None</span>");
    }

    // ---- pending ----

    @Test
    void aTicketThatIsStillBeingAssessedShowsANoteAndNoValues() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, new AssessmentView("PENDING", null, null, null, "NONE", false, List.of()));

        String card = card(page(TECH));

        assertThat(card).contains("id=\"assessment-pending\"").contains("waiting for its first assessment")
                .doesNotContain("id=\"assessment-score\"").doesNotContain("id=\"assessment-reason\"")
                .doesNotContain("id=\"assessment-decisions\"").doesNotContain("<table");
    }

    // ---- the last decisions ----

    @Test
    void theLastDecisionsAreListedNewestFirst() throws Exception {
        theTicketPageOpensFor(ADMIN);
        theAssessmentIs(ADMIN, new AssessmentView("CRITICAL", 80, "ADMIN", "The exam hall needs it today.", "NONE",
                false, List.of(
                decision(12, "CRITICAL", 80, "ADMIN", "The exam hall needs it today.", 0),
                decision(9, "HIGH", 62, "AI", "Several reports from the same room.", 1),
                decision(4, "MEDIUM", 35, "RULES", "Rules: category weight 35", 2))));

        String card = card(page(ADMIN));
        String decisions = card.substring(card.indexOf("id=\"assessment-decisions\""));

        assertThat(decisions).contains("Last decisions")
                .contains("1 Dec 2026, 09:00").contains("1 Dec 2026, 08:00").contains("1 Dec 2026, 07:00")
                .contains(">Critical</span>").contains(">High</span>").contains(">Medium</span>")
                .contains("<td>80</td>").contains("<td>62</td>").contains("<td>35</td>")
                .contains(">Admin</span>").contains(">AI</span>").contains(">Rules</span>")
                .contains("<td>The exam hall needs it today.</td>")
                .contains("<td>Several reports from the same room.</td>")
                .contains("<td>Rules: category weight 35</td>");
        assertThat(decisions.indexOf("exam hall")).isLessThan(decisions.indexOf("Several reports"));
        assertThat(decisions.indexOf("Several reports")).isLessThan(decisions.indexOf("category weight 35"));
        assertThat(count(decisions, "<tr")).as("the heading row and three decisions").isEqualTo(4);
    }

    @Test
    void anAssessmentWithoutStoredDecisionsHasNoTableAndSaysThereIsNoReason() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, new AssessmentView("HIGH", 60, "RULES", null, "NONE", false, List.of()));

        String card = card(page(TECH));

        assertThat(field(card, "assessment-reason")).contains(">No reason was recorded.");
        assertThat(card).doesNotContain("id=\"assessment-decisions\"").doesNotContain("<table");
    }

    // ---- escaping ----

    @Test
    void aReasonWithMarkupIsShownAsTextEverywhereOnTheCard() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, new AssessmentView("HIGH", 62, "AI", HOSTILE, "NONE", false,
                List.of(decision(9, "HIGH", 62, "AI", HOSTILE, 0))));

        String html = page(TECH);

        assertThat(html).doesNotContain(HOSTILE);
        // The reason of the card and the reason in the decision row.
        assertThat(count(card(html), HOSTILE_ESCAPED)).isEqualTo(2);
    }

    @Test
    void theCardHasNoFormAndNoLinkThatChangesAnything() throws Exception {
        theTicketPageOpensFor(TECH);
        theAssessmentIs(TECH, rulesHigh());

        assertThat(card(page(TECH))).doesNotContain("<form").doesNotContain("<a ").doesNotContain("<button");
    }

    // ---- the panel itself ----

    @Test
    void thePanelGivesOneAttributeForStaffAndNoneForAReporter() {
        QueueService service = mock(QueueService.class);
        AssessmentView view = rulesHigh();
        when(service.assessmentFor(TECH, 7, IP)).thenReturn(Optional.of(view));
        when(service.assessmentFor(USER, 7, IP)).thenReturn(Optional.empty());
        TriageTicketPanel panel = new TriageTicketPanel(service);

        assertThat(panel.attributes(TECH, 7, IP)).isEqualTo(Map.of("triagePanel", view));
        assertThat(panel.attributes(USER, 7, IP)).isEmpty();
        assertThat(TriageTicketPanel.ATTRIBUTE).isEqualTo("triagePanel");
    }
}
