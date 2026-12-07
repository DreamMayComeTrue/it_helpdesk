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
import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.WebDataBinder;

/**
 * The assign page and the workload page through MockMvc: real interceptors and
 * templates, mocked QueueService (AC-6, AC-7, AC-36, AC-37).
 */
@WebMvcTest(controllers = AssignmentController.class)
class AssignmentControllerTest {

    private static final String IP = "127.0.0.1";
    private static final long TICKET_ID = 5;
    private static final String PATH = "/triage/5/assign";
    private static final String WORKLOAD = "/admin/workload";
    private static final String TITLE = "Cannot connect to the internet";
    /** Text that would run as markup if a page did not escape it. */
    private static final String HOSTILE = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final TechnicianOption FARID = new TechnicianOption(2, "Farid Rahman", "ON_DUTY", 1, 0);
    private static final TechnicianOption MEI_LING = new TechnicianOption(3, "Tan Mei Ling", "BUSY", 0, 3);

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

    private static TriageTicketSummary summary(String title, String assigneeName) {
        return new TriageTicketSummary(TICKET_ID, title, "OPEN", "HIGH", 70, "RULES", "ACCESS_CRITICAL", "Network",
                "Block A - Computer Lab 2", "Aina", assigneeName == null ? null : 3L, assigneeName, NINE);
    }

    private void thePageOffers(TechnicianOption... technicians) {
        when(queueService.assignPage(ADMIN, TICKET_ID, IP))
                .thenReturn(new AssignPage(summary(TITLE, null), List.of(technicians)));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andExpect(view().name("triage/assign"))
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

    private void nothingWasAssigned() {
        verify(queueService, never()).assign(any(), anyLong(), anyLong(), any());
    }

    // ---- roles (RoleGuard) and CSRF ----

    @ParameterizedTest
    @ValueSource(strings = {PATH, WORKLOAD})
    void aTechnicianCannotOpenTheAssignPageOrTheWorkload(String path) throws Exception {
        mvc.perform(get(path).session(session(TECH))).andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET " + path), anyString());
        verifyNoInteractions(queueService);
    }

    @Test
    void aTechnicianCannotAssignATicketNotEvenToThemselves() throws Exception {
        mvc.perform(postAs(TECH).param("technicianId", String.valueOf(TECH.id())))
                .andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST " + PATH), anyString());
        verifyNoInteractions(queueService);
    }

    @Test
    void aUserCannotReachTheAssignPageOrTheWorkload() throws Exception {
        mvc.perform(get(PATH).session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(postAs(USER).param("technicianId", "2")).andExpect(status().isForbidden());
        mvc.perform(get(WORKLOAD).session(session(USER))).andExpect(status().isForbidden());

        verifyNoInteractions(queueService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get(PATH)).andExpect(redirectedUrl("/login"));
        mvc.perform(post(PATH).param("_csrf", TOKEN).param("technicianId", "2")).andExpect(redirectedUrl("/login"));
        mvc.perform(get(WORKLOAD)).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(queueService);
    }

    @Test
    void anAssignmentWithoutTheTokenOrWithAWrongOneIsRefusedBeforeTheService() throws Exception {
        mvc.perform(post(PATH).session(session(ADMIN)).param("technicianId", "2"))
                .andExpect(status().isForbidden());
        mvc.perform(post(PATH).session(session(ADMIN)).param("_csrf", "wrong-token").param("technicianId", "2"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(queueService);
    }

    @Test
    void theServiceRefusingIsThe403Page() throws Exception {
        // The second lock, behind RoleGuard.
        when(queueService.assignPage(ADMIN, TICKET_ID, IP)).thenThrow(new ForbiddenException("No access"));
        when(queueService.workload(ADMIN)).thenThrow(new ForbiddenException("No access"));

        mvc.perform(get(PATH).session(session(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(postAs(ADMIN).param("technicianId", "2")).andExpect(status().isForbidden());
        mvc.perform(get(WORKLOAD).session(session(ADMIN))).andExpect(status().isForbidden());

        nothingWasAssigned();
    }

    @Test
    void aTicketThatDoesNotExistIsThe404Page() throws Exception {
        when(queueService.assignPage(ADMIN, TICKET_ID, IP)).thenThrow(new NotFoundException("Ticket not found"));

        mvc.perform(get(PATH).session(session(ADMIN))).andExpect(status().isNotFound());
        mvc.perform(postAs(ADMIN).param("technicianId", "2")).andExpect(status().isNotFound());

        nothingWasAssigned();
    }

    // ---- the page ----

    @Test
    void thePageShowsTheTicketAndTheTechniciansWithTheirDutyAndCounts() throws Exception {
        thePageOffers(FARID, MEI_LING);

        String html = body(get(PATH).session(session(ADMIN)));

        assertThat(section(html, "assign-ticket")).contains("<a href=\"/tickets/5\">").contains(">#5</span>")
                .contains(TITLE).contains(">Open</span>").contains(">High</span>").contains(">Access critical</span>")
                .contains("Network").contains("Block A - Computer Lab 2").contains("Aina").contains("Not assigned");

        String form = section(html, "assign-form");
        assertThat(form).contains("action=\"/triage/5/assign\"").contains("method=\"post\"")
                .contains("name=\"_csrf\" value=\"" + TOKEN + "\"")
                .contains("<option value=\"\">Choose a technician</option>")
                .contains("<option value=\"2\">Farid Rahman (On duty, 1 open, 0 in progress)</option>")
                .contains("<option value=\"3\">Tan Mei Ling (Busy, 0 open, 3 in progress)</option>")
                .doesNotContain("selected").doesNotContain("is-invalid").doesNotContain("No technician is");
        assertThat(count(form, "<option")).isEqualTo(3);
        nothingWasAssigned();
    }

    @Test
    void thePageNamesTheCurrentAssigneeOfAnOpenTicket() throws Exception {
        when(queueService.assignPage(ADMIN, TICKET_ID, IP))
                .thenReturn(new AssignPage(summary(TITLE, "Tan Mei Ling"), List.of(FARID, MEI_LING)));

        String html = body(get(PATH).session(session(ADMIN)));

        assertThat(html.substring(html.indexOf("id=\"current-assignee\""))).contains(">Tan Mei Ling</dd>");
    }

    @Test
    void withNobodyOnDutyThePageSaysSoAndHasNoForm() throws Exception {
        thePageOffers();

        String form = section(body(get(PATH).session(session(ADMIN))), "assign-form");

        assertThat(form).contains("No technician is on duty or busy right now").doesNotContain("<form")
                .doesNotContain("<select");
    }

    @Test
    void aTitleAndATechnicianNameWithMarkupAreShownAsText() throws Exception {
        when(queueService.assignPage(ADMIN, TICKET_ID, IP)).thenReturn(new AssignPage(summary(HOSTILE, null),
                List.of(new TechnicianOption(2, HOSTILE, "ON_DUTY", 0, 0))));

        String html = body(get(PATH).session(session(ADMIN)));

        assertThat(html).doesNotContain(HOSTILE);
        assertThat(count(html, HOSTILE_ESCAPED)).isEqualTo(2);
    }

    @Test
    void thePageOfATicketThatIsNotOpenGoesToTheTicketWithAMessage() throws Exception {
        when(queueService.assignPage(ADMIN, TICKET_ID, IP))
                .thenThrow(new TicketStateException(QueueServiceImpl.ASSIGN_NOT_OPEN));

        mvc.perform(get(PATH).session(session(ADMIN)))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.ASSIGN_NOT_OPEN));
    }

    @Test
    void theGetPageNeverTakesAChoiceFromTheUrl() throws Exception {
        thePageOffers(FARID, MEI_LING);

        String form = section(body(get(PATH).session(session(ADMIN)).param("technicianId", "3")), "assign-form");

        assertThat(form).doesNotContain("selected");
        nothingWasAssigned();
    }

    // ---- the assignment ----

    @Test
    void anAssignmentIsSavedAndTheAdminGoesBackToTheQueue() throws Exception {
        thePageOffers(FARID, MEI_LING);

        mvc.perform(postAs(ADMIN).param("technicianId", "3"))
                .andExpect(redirectedUrl("/triage/queue"))
                .andExpect(flash().attribute("success", "Ticket #5 was assigned. It stays open until work starts."));

        verify(queueService).assign(ADMIN, TICKET_ID, 3, IP);
    }

    @Test
    void onlyTheTechnicianIsTakenFromTheRequest() throws Exception {
        thePageOffers(FARID, MEI_LING);

        mvc.perform(postAs(ADMIN).param("technicianId", "2").param("ticketId", "9").param("id", "9")
                        .param("assigneeId", "3").param("actorId", "20").param("status", "IN_PROGRESS"))
                .andExpect(redirectedUrl("/triage/queue"));

        verify(queueService).assign(ADMIN, TICKET_ID, 2, IP);
    }

    @Test
    void theBinderAllowsTheTechnicianOnly() {
        WebDataBinder binder = new WebDataBinder(new AssignForm(), AssignmentController.FORM);

        new AssignmentController(queueService).bindTechnicianOnly(binder);

        assertThat(binder.getAllowedFields()).containsExactly("technicianId");
        assertThat(binder.getBindingErrorProcessor()).isExactlyInstanceOf(ChoiceErrorProcessor.class);
    }

    // ---- validation ----

    @Test
    void aFormWithoutATechnicianShowsTheMessageAndSavesNothing() throws Exception {
        thePageOffers(FARID, MEI_LING);

        String empty = section(body(postAs(ADMIN).param("technicianId", "")), "assign-form");
        String missing = section(body(postAs(ADMIN)), "assign-form");

        assertThat(empty).contains(AssignForm.TECHNICIAN_REQUIRED).contains("is-invalid")
                .doesNotContain(AssignForm.TECHNICIAN_UNKNOWN);
        assertThat(missing).contains(AssignForm.TECHNICIAN_REQUIRED);
        nothingWasAssigned();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "2 OR 1=1", "1.5", "99999999999999999999", "<b>2</b>"})
    void aTechnicianThatIsNotANumberGetsTheNormalMessageAndIsNotEchoed(String tampered) throws Exception {
        thePageOffers(FARID, MEI_LING);

        String html = body(postAs(ADMIN).param("technicianId", tampered));

        String form = section(html, "assign-form");
        assertThat(form).contains(AssignForm.TECHNICIAN_REQUIRED).doesNotContain("selected")
                // Never the conversion error with its class names.
                .doesNotContain("NumberFormatException").doesNotContain("java.lang");
        assertThat(html).doesNotContain(tampered);
        nothingWasAssigned();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "4", "10", "20", "0", "-2"})
    void aPersonWhoIsNotOfferedIsRefused(String notOffered) throws Exception {
        // An admin, a technician on leave, a user: none of them is in the list the service built.
        thePageOffers(FARID, MEI_LING);

        String form = section(body(postAs(ADMIN).param("technicianId", notOffered)), "assign-form");

        assertThat(form).contains(AssignForm.TECHNICIAN_UNKNOWN).contains("is-invalid").doesNotContain("selected");
        nothingWasAssigned();
    }

    // ---- what the service refuses ----

    @Test
    void whenTheTechnicianWentOffDutyJustNowTheFormComesBackWithTheFieldMessage() throws Exception {
        thePageOffers(FARID, MEI_LING);
        doThrow(new IllegalArgumentException("Not an assignable technician")).when(queueService)
                .assign(ADMIN, TICKET_ID, 2, IP);

        String form = section(body(postAs(ADMIN).param("technicianId", "2")), "assign-form");

        assertThat(form).contains(AssignForm.TECHNICIAN_UNKNOWN).contains("is-invalid")
                // The text of the exception is for the log, not for the page.
                .doesNotContain("Not an assignable technician");
    }

    @Test
    void anAssignmentOfATicketThatIsNoLongerOpenGoesToTheTicketWithTheMessage() throws Exception {
        thePageOffers(FARID, MEI_LING);
        doThrow(new TicketStateException(QueueServiceImpl.ASSIGN_NOT_OPEN)).when(queueService)
                .assign(ADMIN, TICKET_ID, 2, IP);

        mvc.perform(postAs(ADMIN).param("technicianId", "2"))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.ASSIGN_NOT_OPEN))
                .andExpect(flash().attributeCount(1));
    }

    @Test
    void aPostForATicketThatIsNotOpenNeverReachesTheAssignment() throws Exception {
        when(queueService.assignPage(ADMIN, TICKET_ID, IP))
                .thenThrow(new TicketStateException(QueueServiceImpl.ASSIGN_NOT_OPEN));

        mvc.perform(postAs(ADMIN).param("technicianId", "2"))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.ASSIGN_NOT_OPEN));

        nothingWasAssigned();
    }

    // ---- workload ----

    @Test
    void theWorkloadListsEveryActiveTechnicianWithDutyAndCounts() throws Exception {
        when(queueService.workload(ADMIN)).thenReturn(List.of(
                new TechnicianWorkload(2, "Farid Rahman", "ON_DUTY", 1, 4, 2),
                new TechnicianWorkload(4, "Kumar Subramaniam", "ON_LEAVE", 0, 0, 0)));

        String html = mvc.perform(get(WORKLOAD).session(session(ADMIN)))
                .andExpect(status().isOk()).andExpect(view().name("triage/workload"))
                .andReturn().getResponse().getContentAsString();

        String table = html.substring(html.indexOf("id=\"workload\""), html.indexOf("</table>"));
        assertThat(table).contains("Technician").contains("Duty").contains("Open, assigned").contains("In progress")
                .contains("Awaiting confirmation")
                .contains("<td>Farid Rahman</td>").contains(">On duty</span>")
                .contains("<td>1</td>").contains("<td>4</td>").contains("<td>2</td>")
                .contains("<td>Kumar Subramaniam</td>").contains(">On leave</span>").contains("<td>0</td>");
        assertThat(table.indexOf("Farid Rahman")).isLessThan(table.indexOf("Kumar Subramaniam"));
        // The page only shows numbers: it changes nothing. The one form is the logout form of the layout.
        assertThat(count(html, "<form")).isEqualTo(1);
        assertThat(html).doesNotContain("There are no active technicians.");
    }

    @Test
    void theWorkloadWithoutTechniciansSaysSo() throws Exception {
        when(queueService.workload(ADMIN)).thenReturn(List.of());

        mvc.perform(get(WORKLOAD).session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("There are no active technicians.")));
    }

    @Test
    void aTechnicianNameWithMarkupIsShownAsTextInTheWorkload() throws Exception {
        when(queueService.workload(ADMIN)).thenReturn(List.of(new TechnicianWorkload(2, HOSTILE, "BUSY", 0, 0, 0)));

        String html = mvc.perform(get(WORKLOAD).session(session(ADMIN))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain(HOSTILE).contains(HOSTILE_ESCAPED).contains(">Busy</span>");
    }

    @Test
    void theWorkloadAnswersToGetOnly() throws Exception {
        mvc.perform(post(WORKLOAD).session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(queueService);
    }
}
