package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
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
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.WebDataBinder;

/** The override page through MockMvc: real interceptors and templates, mocked QueueService (AC-6, AC-7, AC-35). */
@WebMvcTest(controllers = OverrideController.class)
class OverrideControllerTest {

    private static final String IP = "127.0.0.1";
    private static final long TICKET_ID = 5;
    private static final String PATH = "/triage/5/override";
    private static final String TITLE = "Cannot connect to the internet";
    private static final String REASON = "The dean's lecture starts in ten minutes.";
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

    private static MockHttpServletRequestBuilder postAs(SessionUser who) {
        return post(PATH).session(session(who)).param("_csrf", TOKEN);
    }

    private static TriageTicketSummary summary(String title, String priority, Integer score, String source) {
        return new TriageTicketSummary(TICKET_ID, title, "OPEN", priority, score, source, "NONE", "Network",
                "Block A - Computer Lab 2", "Aina", null, null, NINE);
    }

    private void thePageShows(OverridePage page) {
        when(queueService.overridePage(ADMIN, TICKET_ID, IP)).thenReturn(page);
    }

    private void anAssessedTicket() {
        thePageShows(new OverridePage(summary(TITLE, "HIGH", 70, "RULES"), List.of(
                new AiDecision(9, "HIGH", 70, "Rules: category weight 70", false, false, "RULES", null, NINE),
                new AiDecision(4, "LOW", 0, "Wrong room, nobody is affected.", null, null, "ADMIN", null,
                        NINE.minusHours(2)))));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andExpect(view().name("triage/override"))
                .andReturn().getResponse().getContentAsString();
    }

    /** The part of the page from the element with this id to the end of its section. */
    private static String section(String html, String id) {
        int start = html.indexOf("id=\"" + id + "\"");
        assertThat(start).as("the page has #" + id).isNotNegative();
        int end = html.indexOf("</section>", start);
        return html.substring(start, end < 0 ? html.length() : end);
    }

    /** The first tag that contains the marker, from its opening bracket to its closing one. */
    private static String tagWith(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as("the page contains " + marker).isNotNegative();
        return html.substring(html.lastIndexOf('<', at), html.indexOf('>', at) + 1);
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    private void nothingWasOverridden() {
        verify(queueService, never()).override(any(), anyLong(), any(), any(), any());
    }

    // ---- roles (RoleGuard) and CSRF ----

    @Test
    void aTechnicianCannotOpenTheOverridePage() throws Exception {
        mvc.perform(get(PATH).session(session(TECH))).andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET " + PATH), anyString());
        verifyNoInteractions(queueService);
    }

    @Test
    void aTechnicianCannotPostAnOverride() throws Exception {
        mvc.perform(postAs(TECH).param("priority", "CRITICAL").param("reason", REASON))
                .andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST " + PATH), anyString());
        verifyNoInteractions(queueService);
    }

    @Test
    void aUserCannotReachTheOverride() throws Exception {
        mvc.perform(get(PATH).session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(postAs(USER).param("priority", "CRITICAL").param("reason", REASON))
                .andExpect(status().isForbidden());

        verifyNoInteractions(queueService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get(PATH)).andExpect(redirectedUrl("/login"));
        mvc.perform(post(PATH).param("_csrf", TOKEN).param("priority", "HIGH").param("reason", REASON))
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(queueService);
    }

    @Test
    void anOverrideWithoutTheTokenOrWithAWrongOneIsRefusedBeforeTheService() throws Exception {
        mvc.perform(post(PATH).session(session(ADMIN)).param("priority", "HIGH").param("reason", REASON))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH).session(session(ADMIN)).param("_csrf", "wrong-token").param("priority", "HIGH")
                        .param("reason", REASON))
                .andExpect(status().isForbidden());

        verifyNoInteractions(queueService);
    }

    @Test
    void theServiceRefusingIsThe403Page() throws Exception {
        // The second lock, behind RoleGuard.
        when(queueService.overridePage(ADMIN, TICKET_ID, IP)).thenThrow(new ForbiddenException("No access"));
        doThrow(new ForbiddenException("No access")).when(queueService)
                .override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);

        mvc.perform(get(PATH).session(session(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(postAs(ADMIN).param("priority", "HIGH").param("reason", REASON))
                .andExpect(status().isForbidden());
    }

    @Test
    void aTicketThatDoesNotExistIsThe404Page() throws Exception {
        when(queueService.overridePage(ADMIN, TICKET_ID, IP)).thenThrow(new NotFoundException("Ticket not found"));
        doThrow(new NotFoundException("Ticket not found")).when(queueService)
                .override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);

        mvc.perform(get(PATH).session(session(ADMIN))).andExpect(status().isNotFound());
        mvc.perform(postAs(ADMIN).param("priority", "HIGH").param("reason", REASON))
                .andExpect(status().isNotFound());
    }

    // ---- the page ----

    @Test
    void thePageShowsTheTicketItsCurrentPriorityAndTheForm() throws Exception {
        anAssessedTicket();

        String html = body(get(PATH).session(session(ADMIN)));

        String ticket = section(html, "override-ticket");
        assertThat(ticket).contains("<a href=\"/tickets/5\">").contains(">#5</span>").contains(TITLE)
                .contains(">Open</span>").contains("Network").contains("Block A - Computer Lab 2").contains("Aina")
                .contains("Not assigned");
        assertThat(section(html, "current-priority")).contains(">High</span>");
        assertThat(html.substring(html.indexOf("id=\"current-score\""))).contains(">70</dd>");
        assertThat(section(html, "current-source")).contains(">Rules</span>").doesNotContain("Not assessed yet");

        String form = section(html, "override-form");
        assertThat(form).contains("action=\"/triage/5/override\"").contains("method=\"post\"")
                .contains("name=\"_csrf\" value=\"" + TOKEN + "\"")
                // No priority is chosen for the admin: the placeholder is the selected line.
                .contains("<option value=\"\" selected=\"selected\">Choose a priority</option>")
                .contains("<option value=\"LOW\">Low</option>")
                .contains("<option value=\"MEDIUM\">Medium</option>")
                .contains("<option value=\"HIGH\">High</option>")
                .contains("<option value=\"CRITICAL\">Critical</option>")
                .contains("name=\"reason\"").contains("maxlength=\"200\"")
                // PENDING is never offered.
                .doesNotContain("PENDING").doesNotContain("is-invalid");
        assertThat(count(form, "<option")).isEqualTo(5);
        assertThat(count(form, "selected=")).isEqualTo(1);
        // The override form and the logout form of the layout.
        assertThat(count(html, "<form")).isEqualTo(2);
        nothingWasOverridden();
    }

    @Test
    void theLastDecisionsAreListedNewestFirstWithTheirReasons() throws Exception {
        anAssessedTicket();

        String decisions = section(body(get(PATH).session(session(ADMIN))), "override-decisions");

        assertThat(decisions).contains("1 Dec 2026, 09:00").contains("1 Dec 2026, 07:00")
                .contains(">Rules</span>").contains(">Admin</span>").contains("<td>70</td>").contains("<td>0</td>")
                .contains("<td>Rules: category weight 70</td>").contains("<td>Wrong room, nobody is affected.</td>")
                .doesNotContain("has not been assessed");
        assertThat(decisions.indexOf("category weight 70")).isLessThan(decisions.indexOf("Wrong room"));
    }

    @Test
    void aTicketThatWasNeverAssessedSaysSo() throws Exception {
        thePageShows(new OverridePage(summary(TITLE, "PENDING", null, null), List.of()));

        String html = body(get(PATH).session(session(ADMIN)));

        assertThat(section(html, "current-priority")).contains(">Being assessed</span>");
        assertThat(html.substring(html.indexOf("id=\"current-score\""))).contains(">Not assessed yet</dd>");
        assertThat(section(html, "current-source")).contains("Not assessed yet");
        assertThat(section(html, "override-decisions")).contains("This ticket has not been assessed yet.")
                .doesNotContain("<table");
    }

    @Test
    void aTitleAndAReasonWithMarkupAreShownAsText() throws Exception {
        thePageShows(new OverridePage(summary(HOSTILE, "HIGH", 70, "AI"), List.of(
                new AiDecision(9, "HIGH", 70, HOSTILE, false, false, "AI", "qwen3.5", NINE))));

        String html = body(get(PATH).session(session(ADMIN)));

        assertThat(html).doesNotContain(HOSTILE);
        // The title once, the reason once.
        assertThat(count(html, HOSTILE_ESCAPED)).isEqualTo(2);
    }

    @Test
    void thePageOfATicketThatIsNoLongerActiveGoesToTheTicketWithAMessage() throws Exception {
        when(queueService.overridePage(ADMIN, TICKET_ID, IP))
                .thenThrow(new TicketStateException(QueueServiceImpl.OVERRIDE_NOT_ACTIVE));

        mvc.perform(get(PATH).session(session(ADMIN)))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.OVERRIDE_NOT_ACTIVE));
    }

    @Test
    void theGetPageNeverTakesAFormFromTheUrl() throws Exception {
        anAssessedTicket();

        String form = section(body(get(PATH).session(session(ADMIN)).param("priority", "CRITICAL")
                .param("reason", REASON)), "override-form");

        assertThat(form).contains("<option value=\"CRITICAL\">Critical</option>").doesNotContain("dean");
        nothingWasOverridden();
    }

    // ---- the override ----

    @ParameterizedTest
    @CsvSource({"LOW, Low", "MEDIUM, Medium", "HIGH, High", "CRITICAL, Critical"})
    void anOverrideIsSavedAndTheAdminGoesBackToTheQueue(Priority priority, String label) throws Exception {
        mvc.perform(postAs(ADMIN).param("priority", priority.name()).param("reason", REASON))
                .andExpect(redirectedUrl("/triage/queue"))
                .andExpect(flash().attribute("success", "The priority of ticket #5 is now " + label + "."));

        verify(queueService).override(ADMIN, TICKET_ID, priority, REASON, IP);
        // The page is not built again after a change.
        verify(queueService, never()).overridePage(any(), anyLong(), any());
    }

    @Test
    void theReasonIsTrimmedBeforeItIsChecked() throws Exception {
        mvc.perform(postAs(ADMIN).param("priority", "HIGH").param("reason", "   " + REASON + "   "))
                .andExpect(redirectedUrl("/triage/queue"));

        verify(queueService).override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);
    }

    @Test
    void onlyThePriorityAndTheReasonAreTakenFromTheRequest() throws Exception {
        mvc.perform(postAs(ADMIN).param("priority", "HIGH").param("reason", REASON).param("score", "100")
                        .param("source", "AI").param("id", "9").param("ticketId", "9").param("actorId", "20")
                        .param("priorityScore", "100").param("urgencyLevel", "LIFE_SAFETY"))
                .andExpect(redirectedUrl("/triage/queue"));

        verify(queueService).override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);
    }

    @Test
    void theBinderAllowsThePriorityAndTheReasonOnly() {
        WebDataBinder binder = new WebDataBinder(new OverrideForm(), OverrideController.FORM);

        new OverrideController(queueService).bindPriorityAndReasonOnly(binder);

        assertThat(binder.getAllowedFields()).containsExactly("priority", "reason");
    }

    // ---- validation ----

    @Test
    void anEmptyFormShowsOneMessagePerFieldAndSavesNothing() throws Exception {
        anAssessedTicket();

        String form = section(body(postAs(ADMIN).param("priority", "").param("reason", "   ")), "override-form");

        assertThat(form).contains(OverrideForm.PRIORITY_REQUIRED).contains(OverrideForm.REASON_REQUIRED)
                .doesNotContain(OverrideForm.PRIORITY_UNKNOWN).doesNotContain(OverrideForm.REASON_LENGTH);
        assertThat(count(form, "is-invalid")).isEqualTo(2);
        nothingWasOverridden();
    }

    @Test
    void aFormWithoutAnyFieldIsRefusedTheSameWay() throws Exception {
        anAssessedTicket();

        String form = section(body(postAs(ADMIN)), "override-form");

        assertThat(form).contains(OverrideForm.PRIORITY_REQUIRED).contains(OverrideForm.REASON_REQUIRED);
        nothingWasOverridden();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "URGENT", "high", "CRITICAL ' OR 1=1", "0", "ADMIN"})
    void aPriorityThatIsNotInTheListIsRefused(String tampered) throws Exception {
        anAssessedTicket();

        String html = body(postAs(ADMIN).param("priority", tampered).param("reason", REASON));

        String form = section(html, "override-form");
        assertThat(form).contains(OverrideForm.PRIORITY_UNKNOWN).doesNotContain("selected");
        // The reason that was typed is kept, so only the list has to be used again.
        assertThat(tagWith(form, "name=\"reason\"")).contains("The dean&#39;s lecture starts in ten minutes.");
        nothingWasOverridden();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 201, 500})
    void aReasonOfTheWrongLengthIsRefused(int length) throws Exception {
        anAssessedTicket();

        String form = section(body(postAs(ADMIN).param("priority", "HIGH").param("reason", "r".repeat(length))),
                "override-form");

        assertThat(form).contains(OverrideForm.REASON_LENGTH).doesNotContain(OverrideForm.REASON_REQUIRED)
                // The valid choice is kept.
                .contains("<option value=\"HIGH\" selected=\"selected\">High</option>");
        nothingWasOverridden();
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 200})
    void aReasonOfFiveOrOfTwoHundredCharactersIsAccepted(int length) throws Exception {
        mvc.perform(postAs(ADMIN).param("priority", "LOW").param("reason", "r".repeat(length)))
                .andExpect(redirectedUrl("/triage/queue"));

        verify(queueService).override(ADMIN, TICKET_ID, Priority.LOW, "r".repeat(length), IP);
    }

    @Test
    void aReasonWithMarkupComesBackEscapedInTheForm() throws Exception {
        anAssessedTicket();

        String html = body(postAs(ADMIN).param("priority", "").param("reason", HOSTILE));

        assertThat(html).doesNotContain(HOSTILE);
        assertThat(tagWith(html, "name=\"reason\"")).contains(HOSTILE_ESCAPED);
    }

    // ---- what the service refuses ----

    @Test
    void anOverrideOfATicketThatChangedGoesToTheTicketWithTheMessage() throws Exception {
        doThrow(new TicketStateException(QueueServiceImpl.CHANGED_JUST_NOW)).when(queueService)
                .override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);

        mvc.perform(postAs(ADMIN).param("priority", "HIGH").param("reason", REASON))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.CHANGED_JUST_NOW))
                .andExpect(flash().attributeCount(1));
    }

    @Test
    void aFormWithErrorsForATicketThatIsNoLongerActiveGoesToTheTicketToo() throws Exception {
        when(queueService.overridePage(ADMIN, TICKET_ID, IP))
                .thenThrow(new TicketStateException(QueueServiceImpl.OVERRIDE_NOT_ACTIVE));

        mvc.perform(postAs(ADMIN).param("priority", "").param("reason", REASON))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.OVERRIDE_NOT_ACTIVE));

        nothingWasOverridden();
    }

    @Test
    void whenTheServiceRefusesTheValuesTheFormComesBackWithAGeneralMessage() throws Exception {
        anAssessedTicket();
        doThrow(new IllegalArgumentException("The override reason is missing, too short or too long"))
                .when(queueService).override(ADMIN, TICKET_ID, Priority.HIGH, REASON, IP);

        String form = section(body(postAs(ADMIN).param("priority", "HIGH").param("reason", REASON)),
                "override-form");

        assertThat(form).contains("The priority could not be saved. Check the form and try again.")
                // The text of the exception is for the log, not for the page.
                .doesNotContain("too short or too long");
    }

    @Test
    void theOverrideRouteAnswersToGetAndPostOnly() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(PATH)
                        .session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(queueService);
    }
}
