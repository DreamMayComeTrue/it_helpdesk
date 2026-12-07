package com.rootcause.fixdesk.ticket;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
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

/** The ticket pages through MockMvc: real interceptors and templates, mocked TicketService. */
@WebMvcTest(controllers = TicketController.class)
class TicketControllerTest {

    private static final String PHONE = "07-555 0100";
    private static final String SCRIPT = "<script>alert(1)</script>";
    private static final String ESCAPED_SCRIPT = "&lt;script&gt;alert(1)&lt;/script&gt;";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    private static TicketSummary summary(long id, String title, String status, String priority) {
        return new TicketSummary(id, title, status, priority, "NONE", "Network", "Computer Lab 2", "Block A",
                CREATED, CREATED);
    }

    private static TicketView ticketView(String title, String status, boolean inDanger, boolean canEdit,
                                         boolean canCancel) {
        return new TicketView(7, title, "The projector shows no light.\nIt does not answer the remote.", status,
                "PENDING", "NONE", "Projector / AV", "Lecture Room 1", "Block A", false, null, "Aina", null,
                inDanger, true, CREATED, CREATED, canEdit, canCancel, false, PHONE);
    }

    private static final TicketFormOptions OPTIONS = new TicketFormOptions(
            List.of(new Category(1, "Network"), new Category(2, "Projector / AV")),
            List.of(new Location(4, "Lecture Room 1", "Block A", false, null, false),
                    new Location(7, "Block A lift", "Block A", true, "only access to floors 2 to 5", false)),
            PHONE);

    /** A complete, valid new-ticket POST from the given session; tests add or replace parameters. */
    private static MockHttpServletRequestBuilder validCreate(MockHttpSession session) {
        return post("/tickets/new").session(session).param("_csrf", TOKEN)
                .param("title", "Projector will not turn on")
                .param("description", "The ceiling projector shows no light at all.")
                .param("categoryId", "2").param("locationId", "4")
                .param("formInDanger", "false").param("formHasAlternative", "true");
    }

    // ---- new ticket ----

    @Test
    void newFormOffersTheChoicesFromTheServiceAndNoDefaultSafetyAnswer() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        mvc.perform(get("/tickets/new").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(content().string(containsString("action=\"/tickets/new\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString(">Projector / AV</option>")))
                .andExpect(content().string(containsString(">Block A - Lecture Room 1</option>")))
                .andExpect(content().string(containsString(">Block A - Block A lift (critical)</option>")))
                .andExpect(content().string(containsString("name=\"formInDanger\"")))
                .andExpect(content().string(containsString("name=\"formHasAlternative\"")))
                .andExpect(content().string(not(containsString("checked"))))
                .andExpect(content().string(not(containsString("selected"))));
    }

    @Test
    void newFormHasTheKnowledgeBaseSearchAndADisabledAttachmentField() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        mvc.perform(get("/tickets/new").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Check the knowledge base first")))
                .andExpect(content().string(containsString("<form method=\"get\" action=\"/kb\"")))
                .andExpect(content().string(containsString("name=\"q\"")))
                .andExpect(content().string(containsString("Search articles")))
                .andExpect(content().string(containsString("Attachment (images or PDF, up to 5 MB): available soon")))
                .andExpect(content().string(containsString("<input type=\"file\" id=\"attachment\" class=\"form-control\" disabled")))
                .andExpect(content().string(not(containsString("multipart"))));
    }

    @Test
    void newFormHidesTheSecurityNumberUntilYesIsPickedButShowsItWithoutJavaScript() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
        String number = "If anyone is in danger right now, call campus security: " + PHONE;

        String html = mvc.perform(get("/tickets/new").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"danger-help\" class=\"alert alert-danger d-none\"")))
                .andExpect(content().string(containsString("src=\"/js/ticket-form.js\"")))
                .andReturn().getResponse().getContentAsString();

        String noScript = html.substring(html.indexOf("<noscript>"), html.indexOf("</noscript>"));
        assertThat(noScript).contains(number).doesNotContain("d-none");
        assertThat(html.substring(0, html.indexOf("<noscript>"))).contains(number);
    }

    @Test
    void theFormScriptIsALocalFileThatNeverWritesMarkup() throws Exception {
        mvc.perform(get("/js/ticket-form.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("danger-help")))
                .andExpect(content().string(not(containsString("innerHTML"))))
                .andExpect(content().string(not(containsString("http"))));
    }

    @Test
    void staffCannotOpenOrPostTheNewTicketForm() throws Exception {
        mvc.perform(get("/tickets/new").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(get("/tickets/new").session(session(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(validCreate(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(validCreate(session(ADMIN))).andExpect(status().isForbidden());

        verifyNoInteractions(ticketService);
    }

    @Test
    void createWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/tickets/new").session(session(USER))
                        .param("title", "Projector will not turn on")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(ticketService);
    }

    @Test
    void blankCreateShowsEveryFieldErrorAndSavesNothing() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", " ").param("description", "")
                        .param("categoryId", "").param("locationId", ""))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "description", "categoryId",
                        "locationId", "formInDanger", "formHasAlternative"))
                .andExpect(content().string(containsString("Enter a short title.")))
                .andExpect(content().string(containsString("Describe the problem.")))
                .andExpect(content().string(containsString("Choose a category.")))
                .andExpect(content().string(containsString("Choose a location.")))
                .andExpect(content().string(containsString("Tell us whether anyone is in danger right now.")))
                .andExpect(content().string(containsString(
                        "Tell us whether there is another way (for example stairs or another room).")))
                .andExpect(content().string(containsString(">Projector / AV</option>")));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void tooShortTitleAndDescriptionAreFieldErrors() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        // Seven spaces around three letters: counted after trimming, so it is still too short.
        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "  abc    ").param("description", "too short")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title", "description"))
                .andExpect(content().string(containsString("Title must be 5 to 150 characters.")))
                .andExpect(content().string(containsString("Description must be 10 to 5000 characters.")));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void validCreateSavesForTheSessionUserAndGoesToTheNewTicket() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
        when(ticketService.create(eq(USER), any(), eq("127.0.0.1"))).thenReturn(42L);

        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "  Projector will not turn on ")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "2").param("locationId", "7")
                        .param("formInDanger", "true").param("formHasAlternative", "false"))
                .andExpect(redirectedUrl("/tickets/42"))
                .andExpect(flash().attributeExists("success"));

        ArgumentCaptor<TicketForm> form = ArgumentCaptor.forClass(TicketForm.class);
        verify(ticketService).create(eq(USER), form.capture(), eq("127.0.0.1"));
        assertThat(form.getValue().getTitle()).isEqualTo("Projector will not turn on");
        assertThat(form.getValue().getCategoryId()).isEqualTo(2L);
        assertThat(form.getValue().getLocationId()).isEqualTo(7L);
        assertThat(form.getValue().getFormInDanger()).isTrue();
        assertThat(form.getValue().getFormHasAlternative()).isFalse();
    }

    @Test
    void aCategoryOrLocationThatWasNotOfferedIsAFieldError() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector will not turn on")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "99").param("locationId", "9")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeHasFieldErrors("form", "categoryId", "locationId"))
                .andExpect(content().string(containsString("Choose a category from the list.")))
                .andExpect(content().string(containsString("Choose a location from the list.")));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aTamperedChoiceGetsTheNormalMessageNotAConversionError() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector will not turn on")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "abc").param("locationId", "4")
                        .param("formInDanger", "maybe").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "categoryId", "formInDanger"))
                .andExpect(model().attributeErrorCount("form", 2))
                .andExpect(content().string(containsString("Choose a category.")))
                .andExpect(content().string(containsString("Tell us whether anyone is in danger right now.")))
                .andExpect(content().string(not(containsString("Failed to convert"))))
                .andExpect(content().string(not(containsString("java.lang"))));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void anInDangerAnswerKeepsTheSecurityNumberVisibleWhenTheFormComesBack() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);

        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "").param("description", "Someone is stuck in the escalator right now.")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "true").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"danger-help\" class=\"alert alert-danger\"")))
                .andExpect(content().string(containsString("Someone is stuck in the escalator right now.")));
    }

    @Test
    void extraPostedFieldsNeverReachTheService() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
        when(ticketService.create(eq(USER), any(), eq("127.0.0.1"))).thenReturn(42L);

        mvc.perform(validCreate(session(USER))
                        .param("reporterId", "1").param("assigneeId", "20").param("status", "CLOSED")
                        .param("priority", "CRITICAL").param("id", "3"))
                .andExpect(redirectedUrl("/tickets/42"));

        // The actor is the session user, and the form type has nowhere to put the extra values.
        verify(ticketService).create(eq(USER), any(TicketForm.class), eq("127.0.0.1"));
        for (Class<?> form : List.of(TicketEditForm.class, TicketForm.class)) {
            assertThat(form.getDeclaredFields()).extracting(Field::getName)
                    .doesNotContain("id", "reporterId", "assigneeId", "status", "priority", "active", "passwordHash");
        }
    }

    @Test
    void aRefusalFromTheServiceComesBackAsAFormError() throws Exception {
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
        when(ticketService.create(eq(USER), any(), eq("127.0.0.1")))
                .thenThrow(new IllegalArgumentException("Unknown or hidden location"));

        mvc.perform(validCreate(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(content().string(containsString("This ticket could not be saved.")))
                .andExpect(content().string(not(containsString("Unknown or hidden location"))));
    }

    // ---- edit ----

    private static TicketEditForm storedValues() {
        TicketEditForm form = new TicketEditForm();
        form.setTitle("Projector will not turn on");
        form.setDescription("The ceiling projector shows no light at all.");
        form.setCategoryId(2L);
        form.setLocationId(7L);
        return form;
    }

    private void ticketSevenCanBeEditedByUser() {
        when(ticketService.editForm(USER, 7, "127.0.0.1")).thenReturn(storedValues());
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(OPTIONS);
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", true, true, true));
    }

    private static MockHttpServletRequestBuilder validEdit(MockHttpSession session) {
        return post("/tickets/7/edit").session(session).param("_csrf", TOKEN)
                .param("title", "Projector flickers and turns off")
                .param("description", "It now turns on, flickers for a minute and goes dark.")
                .param("categoryId", "1").param("locationId", "4");
    }

    @Test
    void editFormShowsTheStoredValuesAndTheSafetyAnswersReadOnly() throws Exception {
        ticketSevenCanBeEditedByUser();

        mvc.perform(get("/tickets/7/edit").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(content().string(containsString("Edit ticket #7")))
                .andExpect(content().string(containsString("action=\"/tickets/7/edit\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("value=\"Projector will not turn on\"")))
                .andExpect(content().string(containsString("<option value=\"7\" selected=\"selected\">Block A - Block A lift (critical)</option>")))
                .andExpect(content().string(containsString("id=\"safety-answers\"")))
                .andExpect(content().string(containsString("These two answers cannot be changed")))
                .andExpect(content().string(containsString("Save changes")))
                .andExpect(content().string(not(containsString("name=\"formInDanger\""))))
                .andExpect(content().string(not(containsString("name=\"formHasAlternative\""))))
                .andExpect(content().string(not(containsString("Check the knowledge base first"))))
                .andExpect(content().string(not(containsString("ticket-form.js"))));
    }

    @Test
    void editFormOfATicketThatIsNoLongerOpenGoesBackToTheTicketWithTheReason() throws Exception {
        when(ticketService.editForm(USER, 7, "127.0.0.1")).thenThrow(new TicketStateException("Only open tickets can be edited."));

        mvc.perform(get("/tickets/7/edit").session(session(USER)))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "Only open tickets can be edited."));
    }

    @Test
    void editFormOfSomeoneElsesTicketIs403() throws Exception {
        when(ticketService.editForm(USER, 8, "127.0.0.1")).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/8/edit").session(session(USER))).andExpect(status().isForbidden());
    }

    @Test
    void validEditSavesTheFourFieldsAndIgnoresPostedSafetyAnswers() throws Exception {
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(OPTIONS);

        mvc.perform(validEdit(session(USER)).param("formInDanger", "true").param("formHasAlternative", "false")
                        .param("status", "CLOSED").param("reporterId", "1"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attributeExists("success"));

        ArgumentCaptor<TicketEditForm> form = ArgumentCaptor.forClass(TicketEditForm.class);
        verify(ticketService).update(eq(USER), eq(7L), form.capture(), eq("127.0.0.1"));
        // A plain TicketEditForm has no safety answers at all, so nothing could carry them to the service.
        assertThat(form.getValue()).isNotInstanceOf(TicketForm.class);
        assertThat(form.getValue().getTitle()).isEqualTo("Projector flickers and turns off");
        assertThat(form.getValue().getDescription()).isEqualTo("It now turns on, flickers for a minute and goes dark.");
        assertThat(form.getValue().getCategoryId()).isEqualTo(1L);
        assertThat(form.getValue().getLocationId()).isEqualTo(4L);
    }

    @Test
    void invalidEditShowsTheFormAgainAndSavesNothing() throws Exception {
        ticketSevenCanBeEditedByUser();

        mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "abc").param("description", "")
                        .param("categoryId", "99").param("locationId", ""))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "description", "categoryId", "locationId"))
                .andExpect(content().string(containsString("Title must be 5 to 150 characters.")))
                .andExpect(content().string(containsString("Choose a category from the list.")))
                .andExpect(content().string(containsString("Choose a location.")))
                .andExpect(content().string(containsString("action=\"/tickets/7/edit\"")));

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void anEditRefusedBecauseOfTheStatusGoesBackToTheTicketWithAnErrorFlash() throws Exception {
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(OPTIONS);
        doThrow(new TicketStateException("This ticket changed while you were editing. It can no longer be edited."))
                .when(ticketService).update(eq(USER), eq(7L), any(), eq("127.0.0.1"));

        mvc.perform(validEdit(session(USER)))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error",
                        "This ticket changed while you were editing. It can no longer be edited."))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @Test
    void anInvalidEditOfATicketThatIsNoLongerOpenAlsoGoesBackToTheTicket() throws Exception {
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(OPTIONS);
        when(ticketService.editForm(USER, 7, "127.0.0.1")).thenThrow(new TicketStateException("Only open tickets can be edited."));

        mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "").param("description", "").param("categoryId", "1").param("locationId", "4"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "Only open tickets can be edited."));

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void anEditOfSomeoneElsesTicketIs403AndSavesNothing() throws Exception {
        when(ticketService.editFormOptions(USER, 8, "127.0.0.1")).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(post("/tickets/8/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector flickers and turns off")
                        .param("description", "It now turns on, flickers for a minute and goes dark.")
                        .param("categoryId", "1").param("locationId", "4"))
                .andExpect(status().isForbidden());

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    // ---- cancel ----

    @Test
    void cancelPassesTheReasonAndGoesBackToTheTicket() throws Exception {
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", "  Fixed it myself. "))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attributeExists("success"));

        verify(ticketService).cancel(USER, 7, "Fixed it myself.", "127.0.0.1");
    }

    @Test
    void cancelWithoutAReasonPassesNone() throws Exception {
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN).param("reason", "   "))
                .andExpect(redirectedUrl("/tickets/7"));
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(ticketService, times(2)).cancel(USER, 7, null, "127.0.0.1");
    }

    @Test
    void aCancelReasonOver500CharactersIsAValidationErrorOnTheTicketPage() throws Exception {
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, true, true));

        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", "x".repeat(501)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andExpect(model().attributeHasFieldErrors("cancelForm", "reason"))
                .andExpect(content().string(containsString("Reason must be at most 500 characters.")))
                .andExpect(content().string(containsString("class=\"collapse mb-3 show\" id=\"cancel-panel\"")));

        verify(ticketService, never()).cancel(any(), anyLong(), any(), any());
    }

    @Test
    void aCancelRefusedBecauseOfTheStatusGoesBackToTheTicketWithAnErrorFlash() throws Exception {
        doThrow(new TicketStateException("This ticket can no longer be cancelled."))
                .when(ticketService).cancel(USER, 7, null, "127.0.0.1");

        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This ticket can no longer be cancelled."))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @Test
    void aCancelOfSomeoneElsesTicketIs403() throws Exception {
        doThrow(new ForbiddenException("No access to this ticket"))
                .when(ticketService).cancel(USER, 8, null, "127.0.0.1");

        mvc.perform(post("/tickets/8/cancel").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isForbidden());
    }

    // ---- edit and cancel: role and CSRF ----

    @Test
    void staffCannotReachEditOrCancelEvenOnATicketTheyCanRead() throws Exception {
        for (SessionUser staff : List.of(TECH, ADMIN)) {
            mvc.perform(get("/tickets/1/edit").session(session(staff))).andExpect(status().isForbidden());
            mvc.perform(post("/tickets/1/edit").session(session(staff)).param("_csrf", TOKEN)
                            .param("title", "Projector flickers and turns off")
                            .param("description", "It now turns on, flickers for a minute and goes dark.")
                            .param("categoryId", "1").param("locationId", "4"))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/tickets/1/cancel").session(session(staff)).param("_csrf", TOKEN))
                    .andExpect(status().isForbidden());
        }

        verifyNoInteractions(ticketService);
    }

    @Test
    void editAndCancelWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/tickets/7/edit").session(session(USER))
                        .param("title", "Projector flickers and turns off")
                        .param("description", "It now turns on, flickers for a minute and goes dark.")
                        .param("categoryId", "1").param("locationId", "4"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("reason", "Fixed it myself."))
                .andExpect(status().isForbidden());
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", "wrong-token"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(ticketService);
    }

    // ---- templates ----

    @Test
    void noTemplateUsesUnescapedTextAndTheTicketPagesHaveNoInlineScript() throws IOException {
        Path templates = Path.of("src/main/resources/templates");
        try (Stream<Path> files = Files.walk(templates)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String html = Files.readString(file);
                assertThat(html).as(file.toString()).doesNotContain("th:utext=");
                if (file.getParent().endsWith("ticket")) {
                    assertThat(html.split("<script", -1).length - 1).as("script tags in " + file)
                            .isEqualTo(html.split("<script th:src=\"@\\{/js/", -1).length - 1);
                    // Nothing is loaded from another host, and no handler is written into the markup.
                    assertThat(html).as(file.toString()).doesNotContain("src=\"http").doesNotContain("href=\"http")
                            .doesNotContain("onclick=");
                }
            }
        }
    }

    // ---- My Tickets ----

    @Test
    void myTicketsShowsTheActorsTicketsInTheOrderTheServiceGave() throws Exception {
        List<TicketSummary> rows = List.of(
                summary(3, "No Wi-Fi in Computer Lab 2", "OPEN", "PENDING"),
                summary(2, "Please install MATLAB", "IN_PROGRESS", "LOW"));
        when(ticketService.listMine(USER, null)).thenReturn(rows);

        String html = mvc.perform(get("/tickets/mine").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/mine"))
                .andExpect(model().attribute("tickets", rows))
                .andExpect(content().string(containsString("href=\"/tickets/3\"")))
                .andExpect(content().string(containsString("Block A - Computer Lab 2")))
                .andExpect(content().string(containsString("Being assessed")))
                .andExpect(content().string(containsString("In progress")))
                .andExpect(content().string(containsString(">Low<")))
                .andReturn().getResponse().getContentAsString();

        assertThat(html.indexOf("No Wi-Fi in Computer Lab 2")).isLessThan(html.indexOf("Please install MATLAB"));
    }

    @Test
    void myTicketsWithNothingReportedShowsTheEmptyState() throws Exception {
        when(ticketService.listMine(USER, null)).thenReturn(List.of());

        mvc.perform(get("/tickets/mine").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("You have not reported any problems yet.")))
                .andExpect(content().string(containsString("href=\"/tickets/new\"")))
                .andExpect(content().string(not(containsString("id=\"my-tickets\""))));
    }

    @Test
    void myTicketsIsForUsersOnly() throws Exception {
        mvc.perform(get("/tickets/mine").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(get("/tickets/mine").session(session(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(get("/tickets/mine")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(ticketService);
    }

    @Test
    void aScriptInATitleIsEscapedOnMyTickets() throws Exception {
        when(ticketService.listMine(USER, null)).thenReturn(List.of(summary(5, SCRIPT, "OPEN", "PENDING")));

        mvc.perform(get("/tickets/mine").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(SCRIPT))))
                .andExpect(content().string(containsString(ESCAPED_SCRIPT)));
    }

    // ---- ticket page ----

    @Test
    void ticketPageShowsTheTicketAndThePlaceholdersForLaterModules() throws Exception {
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, false, false));

        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andExpect(content().string(containsString("Projector will not turn on")))
                .andExpect(content().string(containsString("Block A - Lecture Room 1")))
                .andExpect(content().string(containsString("Not assigned yet")))
                .andExpect(content().string(containsString("Being assessed")))
                .andExpect(content().string(containsString("white-space: pre-wrap")))
                .andExpect(content().string(containsString("no light.\nIt does not")))
                .andExpect(content().string(containsString("id=\"ticket-timeline\"")))
                .andExpect(content().string(containsString("id=\"ticket-actions\"")))
                .andExpect(content().string(containsString("id=\"ticket-comments\"")))
                .andExpect(content().string(not(containsString(PHONE))));
    }

    @Test
    void withoutAPanelFromAnotherModuleThePageKeepsItsPlaceholdersAndIncludesNoFragment() throws Exception {
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, false, false));

        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("workflowPanel", "triagePanel"))
                .andExpect(content().string(containsString("Status history will appear here.")))
                .andExpect(content().string(not(containsString("id=\"ticket-assessment\""))))
                .andExpect(content().string(not(containsString("id=\"workflow-actions\""))))
                .andExpect(content().string(not(containsString("id=\"workflow-timeline\""))));
    }

    @Test
    void staffGetALinkBackToTheQueueInsteadOfMyTickets() throws Exception {
        when(ticketService.get(TECH, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, false, false));
        when(ticketService.get(ADMIN, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, false, false));
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, false, false));

        mvc.perform(get("/tickets/7").session(session(TECH)))
                .andExpect(content().string(containsString("<a href=\"/triage/queue\">Back to the queue</a>")))
                .andExpect(content().string(not(containsString("Back to My Tickets"))));
        mvc.perform(get("/tickets/7").session(session(ADMIN)))
                .andExpect(content().string(containsString("<a href=\"/triage/queue\">Back to the queue</a>")));
        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(content().string(containsString("Back to My Tickets")))
                .andExpect(content().string(not(containsString("Back to the queue"))));
    }

    @Test
    void editAndCancelButtonsAppearOnlyWhenTheServiceAllowsThem() throws Exception {
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "OPEN", false, true, true));
        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/tickets/7/edit\"")))
                .andExpect(content().string(containsString("Cancel ticket")))
                .andExpect(content().string(containsString("<form action=\"/tickets/7/cancel\" method=\"post\"")))
                .andExpect(content().string(containsString("Confirm cancel")))
                .andExpect(content().string(containsString("class=\"collapse mb-3\" id=\"cancel-panel\"")));

        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "IN_PROGRESS", false, false, true));
        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(content().string(not(containsString("href=\"/tickets/7/edit\""))))
                .andExpect(content().string(containsString("action=\"/tickets/7/cancel\"")));

        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "RESOLVED", false, false, false));
        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("id=\"owner-actions\""))))
                .andExpect(content().string(not(containsString("/tickets/7/edit"))))
                .andExpect(content().string(not(containsString("/tickets/7/cancel"))))
                .andExpect(content().string(not(containsString("cancel-panel"))));
    }

    @Test
    void aScriptInATitleOrDescriptionIsEscapedOnTheTicketPage() throws Exception {
        TicketView hostile = new TicketView(7, SCRIPT, "<img src=x onerror=alert(2)>", "OPEN", "PENDING", "NONE",
                "Network", "<b>Lab</b>", "Block A", true, "<i>note</i>", "Aina", null, false, true, CREATED,
                CREATED, false, false, false, PHONE);
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(hostile);

        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(SCRIPT))))
                .andExpect(content().string(containsString(ESCAPED_SCRIPT)))
                .andExpect(content().string(not(containsString("<img src=x"))))
                .andExpect(content().string(not(containsString("<b>Lab</b>"))))
                .andExpect(content().string(not(containsString("<i>note</i>"))));
    }

    @Test
    void anInDangerTicketShowsTheCampusSecurityNumberUntilItIsFinal() throws Exception {
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Someone is stuck", "IN_PROGRESS", true, false, true));
        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(content().string(containsString("call campus security: " + PHONE)));

        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(ticketView("Someone is stuck", "CANCELLED", true, false, false));
        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(PHONE))));
    }

    @Test
    void theAssignedTechnicianAndAnAdminReachTheTicketPage() throws Exception {
        when(ticketService.get(TECH, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "IN_PROGRESS", false, false, false));
        when(ticketService.get(ADMIN, 7, "127.0.0.1")).thenReturn(ticketView("Projector will not turn on", "IN_PROGRESS", false, false, false));

        mvc.perform(get("/tickets/7").session(session(TECH))).andExpect(status().isOk());
        mvc.perform(get("/tickets/7").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Back to My Tickets"))));
    }

    @Test
    void someoneElsesTicketIs403AndAMissingOneIs404() throws Exception {
        when(ticketService.get(USER, 8, "127.0.0.1")).thenThrow(new ForbiddenException("No access to this ticket"));
        when(ticketService.get(USER, 99999, "127.0.0.1")).thenThrow(new NotFoundException("Ticket not found"));

        mvc.perform(get("/tickets/8").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(get("/tickets/99999").session(session(USER))).andExpect(status().isNotFound());
        verify(ticketService).get(USER, 8, "127.0.0.1");
    }

    @Test
    void anIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(get("/tickets/abc").session(session(USER))).andExpect(status().isBadRequest());

        verifyNoInteractions(ticketService);
    }
}
