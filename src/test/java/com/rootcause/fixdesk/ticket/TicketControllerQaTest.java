package com.rootcause.fixdesk.ticket;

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
import static org.mockito.Mockito.verifyNoInteractions;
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
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** QA edge cases for the ticket pages: boundaries, missing and tampered input, rendering in every state. */
@WebMvcTest(controllers = TicketController.class)
class TicketControllerQaTest {

    private static final String PHONE = "07-555 0100";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final TicketFormOptions OPTIONS = new TicketFormOptions(
            List.of(new Category(1, "Network"), new Category(2, "Projector / AV")),
            List.of(new Location(4, "Lecture Room 1", "Block A", false, null, false),
                    new Location(7, "Block A lift", "Block A", true, "only access to floors 2 to 5", false)),
            PHONE);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        stubActive(userService, USER, TECH, ADMIN);
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
    }

    private static MockHttpServletRequestBuilder create(String title, String description) {
        return post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                .param("title", title).param("description", description)
                .param("categoryId", "2").param("locationId", "4")
                .param("formInDanger", "false").param("formHasAlternative", "true");
    }

    private static TicketView ticketView(String status, String priority, String urgency, String assignee,
                                   boolean critical, String note, boolean canEdit, boolean canCancel) {
        return new TicketView(7, "Lift stuck between floors", "Line one\nLine two", status, priority, urgency,
                "Facilities / Access", "Block A lift", "Block A", critical, note, "Aina", assignee, true, false,
                CREATED, CREATED, canEdit, canCancel, false, PHONE);
    }

    // ---- boundaries on the new-ticket form ----

    @Test
    void aTitleOfExactly150CharactersIsAcceptedEvenWithSpacesAround() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);
        String title = "T".repeat(150);

        mvc.perform(create("   " + title + "   ", "The ceiling projector shows no light at all."))
                .andExpect(redirectedUrl("/tickets/5"));

        ArgumentCaptor<TicketForm> form = ArgumentCaptor.forClass(TicketForm.class);
        verify(ticketService).create(eq(USER), form.capture(), any());
        assertThat(form.getValue().getTitle()).isEqualTo(title);
    }

    @Test
    void aTitleOf151CharactersIsAFieldError() throws Exception {
        mvc.perform(create("T".repeat(151), "The ceiling projector shows no light at all."))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title"))
                .andExpect(content().string(containsString("Title must be 5 to 150 characters.")));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aTitleOfExactlyFiveCharactersIsAcceptedAndFourIsNot() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);
        mvc.perform(create("Wi-Fi", "The Wi-Fi in Computer Lab 2 dropped.")).andExpect(redirectedUrl("/tickets/5"));

        mvc.perform(create("WiFi", "The Wi-Fi in Computer Lab 2 dropped."))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title"));
    }

    @Test
    void aDescriptionOfExactly5000CharactersIsAcceptedAnd5001IsNot() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);
        mvc.perform(create("Projector will not turn on", "d".repeat(5000))).andExpect(redirectedUrl("/tickets/5"));

        mvc.perform(create("Projector will not turn on", "d".repeat(5001)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "description"))
                .andExpect(content().string(containsString("Description must be 10 to 5000 characters.")));
    }

    @Test
    void unicodeTextReachesTheServiceUnchanged() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);
        String title = "Projektor rosak 投影仪 💥";
        String description = "Tidak boleh hidup. 没有亮光. Café üñî";

        mvc.perform(create(title, description)).andExpect(redirectedUrl("/tickets/5"));

        ArgumentCaptor<TicketForm> form = ArgumentCaptor.forClass(TicketForm.class);
        verify(ticketService).create(eq(USER), form.capture(), any());
        assertThat(form.getValue().getTitle()).isEqualTo(title);
        assertThat(form.getValue().getDescription()).isEqualTo(description);
    }

    @Test
    void aPostWithNoParametersAtAllIsAFormWithErrorsNotAServerError() throws Exception {
        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "description", "categoryId",
                        "locationId", "formInDanger", "formHasAlternative"));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void anOverflowingOrNegativeIdIsTheNormalChoiceMessage() throws Exception {
        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector will not turn on")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "99999999999999999999999").param("locationId", "-4")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "categoryId", "locationId"))
                .andExpect(content().string(containsString("Choose a category.")))
                .andExpect(content().string(containsString("Choose a location from the list.")))
                .andExpect(content().string(not(containsString("NumberFormatException"))));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aTamperedLocationAndSafetyAnswerGetTheirNormalMessages() throws Exception {
        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector will not turn on")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "2").param("locationId", "4' OR '1'='1")
                        .param("formInDanger", "false").param("formHasAlternative", "perhaps"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "locationId", "formHasAlternative"))
                .andExpect(content().string(containsString("Choose a location.")))
                .andExpect(content().string(containsString(
                        "Tell us whether there is another way (for example stairs or another room).")))
                .andExpect(content().string(not(containsString("OR &#39;1&#39;"))));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aFailedSubmitKeepsTheChosenOptionsAndAnswers() throws Exception {
        String html = mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "").param("description", "Someone is stuck in the lift right now.")
                        .param("categoryId", "2").param("locationId", "7")
                        .param("formInDanger", "true").param("formHasAlternative", "false"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<option value=\"2\" selected=\"selected\">Projector / AV</option>");
        assertThat(html).contains("<option value=\"7\" selected=\"selected\">Block A - Block A lift (critical)</option>");
        assertThat(radio(html, "formInDangerYes")).contains("checked");
        assertThat(radio(html, "formInDangerNo")).doesNotContain("checked");
        assertThat(radio(html, "formHasAlternativeNo")).contains("checked");
        assertThat(radio(html, "formHasAlternativeYes")).doesNotContain("checked");
    }

    /** The whole input tag with the given id. */
    private static String radio(String html, String id) {
        int at = html.indexOf("id=\"" + id + "\"");
        assertThat(at).as("radio " + id).isPositive();
        int start = html.lastIndexOf("<input", at);
        return html.substring(start, html.indexOf('>', at) + 1);
    }

    @Test
    void anUnauthenticatedCreateGoesToLoginAndSavesNothing() throws Exception {
        mvc.perform(post("/tickets/new").param("_csrf", TOKEN).param("title", "Projector will not turn on"))
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void aSessionWhoseUserIsNoLongerActiveCannotCreate() throws Exception {
        MockHttpSession gone = session(new com.rootcause.fixdesk.security.SessionUser(99, "Gone",
                com.rootcause.fixdesk.common.Role.USER));

        mvc.perform(create("Projector will not turn on", "The ceiling projector shows no light at all.")
                        .session(gone))
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(ticketService);
    }

    // ---- edit and cancel ----

    @Test
    void nonNumericIdsOnEditAndCancelAreBadRequests() throws Exception {
        mvc.perform(get("/tickets/abc/edit").session(session(USER))).andExpect(status().isBadRequest());
        mvc.perform(post("/tickets/abc/cancel").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(ticketService);
    }

    @Test
    void aCancelReasonOfExactly500CharactersIsAccepted() throws Exception {
        String reason = "r".repeat(500);

        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", "  " + reason + "  "))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(ticketService).cancel(USER, 7, reason, "127.0.0.1");
    }

    @Test
    void anEditWhoseFormHasErrorsKeepsTheTicketsOwnHiddenLocationSelectable() throws Exception {
        TicketFormOptions withHidden = new TicketFormOptions(OPTIONS.categories(),
                List.of(new Location(4, "Lecture Room 1", "Block A", false, null, false),
                        new Location(9, "Old Server Room", "Block B", false, null, true)),
                PHONE);
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(withHidden);
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("OPEN", "PENDING", "NONE", null, false, null,
                true, true));

        mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "abc").param("description", "Still broken after the weekend.")
                        .param("categoryId", "1").param("locationId", "9"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title"))
                .andExpect(content().string(containsString(
                        "<option value=\"9\" selected=\"selected\">Block B - Old Server Room</option>")));

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    // ---- rendering in every state ----

    @Test
    void theTicketPageRendersAnAssignedUrgentCriticalTicketForTheAssigneeWithoutOwnerActions() throws Exception {
        when(ticketService.get(TECH, 7, "127.0.0.1")).thenReturn(ticketView("IN_PROGRESS", "CRITICAL", "LIFE_SAFETY",
                "Farid", true, null, false, false));

        mvc.perform(get("/tickets/7").session(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Farid")))
                .andExpect(content().string(containsString(">Critical</span>")))
                .andExpect(content().string(containsString("Life safety")))
                .andExpect(content().string(containsString("In progress")))
                .andExpect(content().string(not(containsString("Not assigned yet"))))
                .andExpect(content().string(not(containsString("id=\"owner-actions\""))))
                .andExpect(content().string(not(containsString("Back to My Tickets"))))
                .andExpect(content().string(containsString("call campus security: " + PHONE)));
    }

    @Test
    void theTicketPageRendersEveryStatusAndPriorityWithoutError() throws Exception {
        for (TicketStatus status : TicketStatus.values()) {
            for (String priority : List.of("PENDING", "LOW", "MEDIUM", "HIGH", "CRITICAL")) {
                for (String urgency : List.of("NONE", "ACCESS_CRITICAL", "LIFE_SAFETY")) {
                    when(ticketService.get(ADMIN, 7, "127.0.0.1")).thenReturn(ticketView(status.name(), priority, urgency,
                            null, true, "only access to floors 2 to 5", false, false));
                    mvc.perform(get("/tickets/7").session(session(ADMIN)))
                            .andExpect(status().isOk())
                            .andExpect(content().string(containsString(status.label())));
                }
            }
        }
    }

    @Test
    void myTicketsRendersEveryStatusPriorityAndUrgency() throws Exception {
        List<TicketSummary> rows = new java.util.ArrayList<>();
        long id = 1;
        for (TicketStatus status : TicketStatus.values()) {
            for (String urgency : List.of("NONE", "ACCESS_CRITICAL", "LIFE_SAFETY")) {
                rows.add(new TicketSummary(id++, "Ticket " + id, status.name(), "HIGH", urgency, "Network",
                        "Lab", "Block A", CREATED, CREATED));
            }
        }
        when(ticketService.listMine(USER, null)).thenReturn(rows);

        mvc.perform(get("/tickets/mine").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Cancelled")))
                .andExpect(content().string(containsString("Access critical")))
                .andExpect(content().string(containsString(">High<")));
    }

    @Test
    void everyPostFormOnTheTicketPagesCarriesTheCsrfField() throws Exception {
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("OPEN", "PENDING", "NONE", null, false, null,
                true, true));
        String detail = mvc.perform(get("/tickets/7").session(session(USER)))
                .andReturn().getResponse().getContentAsString();
        String form = mvc.perform(get("/tickets/new").session(session(USER)))
                .andReturn().getResponse().getContentAsString();

        for (String html : List.of(detail, form)) {
            int posts = html.split("method=\"post\"", -1).length - 1;
            int tokens = html.split("name=\"_csrf\" value=\"" + TOKEN + "\"", -1).length - 1;
            assertThat(posts).isPositive();
            assertThat(tokens).isEqualTo(posts);
        }
    }
}
