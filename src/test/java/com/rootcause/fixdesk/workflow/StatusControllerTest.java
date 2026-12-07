package com.rootcause.fixdesk.workflow;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.WebDataBinder;

/** The status actions through MockMvc: real interceptors, mocked StatusService. */
@WebMvcTest(controllers = StatusController.class)
class StatusControllerTest {

    private static final String IP = "127.0.0.1";
    private static final String NOTE = "Replaced the lamp and tested the picture.";
    private static final String REASON = "The picture went dark again after ten minutes.";

    @Autowired
    private MockMvc mvc;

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

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String path) {
        return post(path).session(session(who)).param("_csrf", TOKEN);
    }

    /** The messages of one field of the form that went back to the ticket page with the redirect. */
    private static List<String> fieldMessages(MvcResult result, String formName, String field) {
        Object errors = result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + formName);
        assertThat(errors).as("the errors of " + formName + " travel with the redirect")
                .isInstanceOf(BindingResult.class);
        assertThat(result.getFlashMap().get(formName)).as("the form travels with them").isNotNull();
        return ((BindingResult) errors).getFieldErrors(field).stream().map(FieldError::getDefaultMessage).toList();
    }

    private void theServiceWasNeverCalled() {
        verifyNoInteractions(statusService);
    }

    // ---- roles (RoleGuard) ----

    @Test
    void aUserCannotPostAStatusChange() throws Exception {
        mvc.perform(postAs(USER, "/tickets/5/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /tickets/5/status"),
                anyString());
        theServiceWasNeverCalled();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/tickets/5/confirm", "/tickets/5/reopen", "/tickets/5/rate"})
    void staffCannotConfirmReopenOrRate(String path) throws Exception {
        mvc.perform(postAs(TECH, path).param("reason", REASON).param("rating", "5"))
                .andExpect(status().isForbidden());
        mvc.perform(postAs(ADMIN, path).param("reason", REASON).param("rating", "5"))
                .andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST " + path), anyString());
        verify(auditService).log(eq(ADMIN.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST " + path), anyString());
        theServiceWasNeverCalled();
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(post("/tickets/5/status").param("_csrf", TOKEN).param("toStatus", "IN_PROGRESS"))
                .andExpect(redirectedUrl("/login"));

        theServiceWasNeverCalled();
    }

    // ---- CSRF ----

    @ParameterizedTest
    @CsvSource({"TECH, /tickets/7/status", "USER, /tickets/7/confirm", "USER, /tickets/7/reopen",
            "USER, /tickets/7/rate"})
    void aPostWithoutTheCsrfTokenIsRefusedBeforeTheServiceIsReached(String who, String path) throws Exception {
        MockHttpSession session = session("TECH".equals(who) ? TECH : USER);

        mvc.perform(post(path).session(session).param("toStatus", "IN_PROGRESS").param("reason", REASON)
                        .param("rating", "5"))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).session(session).param("_csrf", "wrong-token").param("toStatus", "IN_PROGRESS")
                        .param("reason", REASON).param("rating", "5"))
                .andExpect(status().isForbidden());

        theServiceWasNeverCalled();
    }

    @Test
    void theStatusRoutesAnswerToPostOnly() throws Exception {
        mvc.perform(get("/tickets/7/status").session(session(TECH))).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/tickets/7/confirm").session(session(USER))).andExpect(status().isMethodNotAllowed());

        theServiceWasNeverCalled();
    }

    // ---- start ----

    @Test
    void startGoesToTheServiceWithTheSessionUserAndThePathIdAndBackToTheTicket() throws Exception {
        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 is now in progress."))
                .andExpect(flash().attribute("error", nullValue()));

        verify(statusService).changeStatus(TECH, 7, TicketStatus.IN_PROGRESS, null, IP);
    }

    @Test
    void anAdminMayPostAStatusChangeToo() throws Exception {
        mvc.perform(postAs(ADMIN, "/tickets/7/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(statusService).changeStatus(ADMIN, 7, TicketStatus.IN_PROGRESS, null, IP);
    }

    // ---- resolve ----

    @Test
    void resolveSendsTheTrimmedNoteWithItsLineBreaksAsTheBrowserCountsThem() throws Exception {
        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED")
                        .param("note", "  Replaced the lamp.\r\nTested the picture.  "))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 was resolved."));

        verify(statusService).changeStatus(TECH, 7, TicketStatus.RESOLVED, "Replaced the lamp.\nTested the picture.",
                IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "    ", "ok", "abcd", "  abcd  "})
    void resolveWithoutANoteOfFiveCharactersGoesBackWithTheFieldMessage(String note) throws Exception {
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED")
                        .param("note", note))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(fieldMessages(result, "statusForm", "note"))
                .containsExactly("Describe the fix in at least 5 characters.");
        theServiceWasNeverCalled();
    }

    @Test
    void resolveWithNoNoteParameterAtAllGetsTheSameMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED"))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(fieldMessages(result, "statusForm", "note"))
                .containsExactly("Describe the fix in at least 5 characters.");
        theServiceWasNeverCalled();
    }

    @Test
    void aNoteLongerThanFiveHundredCharactersIsRefusedWithOneMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED")
                        .param("note", "x".repeat(501)))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(fieldMessages(result, "statusForm", "note"))
                .containsExactly("Keep the note to 500 characters or fewer.");
        theServiceWasNeverCalled();
    }

    @Test
    void aStartWithANoteThatIsTooLongSaysThatTheStatusWasNotChanged() throws Exception {
        // The start form has no note field, so the field message alone would never be seen.
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "IN_PROGRESS")
                        .param("note", "x".repeat(501)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "The status was not changed. Check the form and try again."))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(fieldMessages(result, "statusForm", "note"))
                .containsExactly("Keep the note to 500 characters or fewer.");
        theServiceWasNeverCalled();
    }

    @Test
    void aStartWithANoteOfFiveHundredCharactersGoesThrough() throws Exception {
        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "IN_PROGRESS")
                        .param("note", "x".repeat(500)))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 is now in progress."))
                .andExpect(flash().attribute("error", nullValue()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED"})
    void aNoteThatIsTooLongOnAFormThatShowsItsFieldNeedsNoSecondMessage(String toStatus) throws Exception {
        mvc.perform(postAs(ADMIN, "/tickets/7/status").param("toStatus", toStatus)
                        .param("note", "x".repeat(501)))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", nullValue()))
                .andExpect(flash().attribute("success", nullValue()));

        theServiceWasNeverCalled();
    }

    @Test
    void aNoteOfFiveHundredCharactersWithLineBreaksIsAccepted() throws Exception {
        // 248 + CR LF + 250: the browser counts 499, and so does the server.
        String typed = "x".repeat(248) + "\r\n" + "y".repeat(250);

        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED").param("note", typed))
                .andExpect(flash().attribute("success", "Ticket #7 was resolved."));

        verify(statusService).changeStatus(TECH, 7, TicketStatus.RESOLVED,
                "x".repeat(248) + "\n" + "y".repeat(250), IP);
    }

    // ---- close ----

    @Test
    void anAdminClosesWithOrWithoutANote() throws Exception {
        mvc.perform(postAs(ADMIN, "/tickets/7/status").param("toStatus", "CLOSED").param("note", ""))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 was closed."));
        mvc.perform(postAs(ADMIN, "/tickets/7/status").param("toStatus", "CLOSED")
                        .param("note", "No answer from the reporter."))
                .andExpect(flash().attribute("success", "Ticket #7 was closed."));

        verify(statusService).changeStatus(ADMIN, 7, TicketStatus.CLOSED, null, IP);
        verify(statusService).changeStatus(ADMIN, 7, TicketStatus.CLOSED, "No answer from the reporter.", IP);
    }

    @Test
    void aTechnicianWhoPostsClosedGetsThe403OfTheService() throws Exception {
        doThrow(new ForbiddenException("No access to this ticket"))
                .when(statusService).changeStatus(TECH, 7, TicketStatus.CLOSED, null, IP);

        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "CLOSED"))
                .andExpect(status().isForbidden());
    }

    // ---- a status that is not offered ----

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "CANCELLED", "resolved", "DELETED", "IN_PROGRESS OR 1=1"})
    void aStatusOutsideTheThreeAllowedOnesShowsChooseAValidStatus(String tampered) throws Exception {
        MvcResult result = mvc.perform(postAs(ADMIN, "/tickets/7/status").param("toStatus", tampered)
                        .param("note", NOTE))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(fieldMessages(result, "statusForm", "toStatus")).containsExactly("Choose a valid status.");
        theServiceWasNeverCalled();
    }

    @Test
    void aMissingStatusShowsChooseAStatus() throws Exception {
        MvcResult result = mvc.perform(postAs(ADMIN, "/tickets/7/status").param("note", NOTE))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(fieldMessages(result, "statusForm", "toStatus")).containsExactly("Choose a status.");
        theServiceWasNeverCalled();
    }

    // ---- what the service refuses ----

    @Test
    void aStatusThatDoesNotAllowTheChangeComesBackAsAnErrorMessage() throws Exception {
        doThrow(new TicketStateException("This change is not allowed for a Closed ticket."))
                .when(statusService).changeStatus(TECH, 7, TicketStatus.IN_PROGRESS, null, IP);

        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This change is not allowed for a Closed ticket."))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @Test
    void aValueTheServiceRefusesComesBackAsAGeneralMessageWithoutDetails() throws Exception {
        doThrow(new IllegalArgumentException("The resolution note is missing, too short or too long"))
                .when(statusService).changeStatus(TECH, 7, TicketStatus.RESOLVED, NOTE, IP);

        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED").param("note", NOTE))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This change could not be saved. Check the form and try again."));
    }

    @Test
    void someoneElsesTicketIs403AndAMissingOneIs404() throws Exception {
        doThrow(new ForbiddenException("No access to this ticket"))
                .when(statusService).changeStatus(TECH, 8, TicketStatus.IN_PROGRESS, null, IP);
        doThrow(new NotFoundException("Ticket not found"))
                .when(statusService).changeStatus(TECH, 99999, TicketStatus.IN_PROGRESS, null, IP);
        doThrow(new ForbiddenException("No access to this ticket")).when(statusService).confirm(USER, 8, IP);
        doThrow(new NotFoundException("Ticket not found")).when(statusService).rate(USER, 99999, 5, null, IP);

        mvc.perform(postAs(TECH, "/tickets/8/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().isForbidden());
        mvc.perform(postAs(TECH, "/tickets/99999/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().isNotFound());
        mvc.perform(postAs(USER, "/tickets/8/confirm")).andExpect(status().isForbidden());
        mvc.perform(postAs(USER, "/tickets/99999/rate").param("rating", "5")).andExpect(status().isNotFound());
    }

    @Test
    void aTicketIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(postAs(TECH, "/tickets/abc/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().isBadRequest());

        theServiceWasNeverCalled();
    }

    // ---- only the listed fields are bound ----

    @Test
    void extraParametersNeverReachTheServiceOrTheForm() throws Exception {
        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "IN_PROGRESS")
                        .param("assigneeId", "21").param("status", "CLOSED").param("reporterId", "20")
                        .param("ticketId", "8").param("id", "8").param("actorId", "1"))
                .andExpect(redirectedUrl("/tickets/7"));

        // The ticket from the path and the actor from the session: nothing else was taken from the request.
        verify(statusService).changeStatus(TECH, 7, TicketStatus.IN_PROGRESS, null, IP);
    }

    @Test
    void eachBinderAllowsOnlyTheFieldsOfItsForm() {
        StatusController controller = new StatusController(statusService);
        WebDataBinder statusBinder = new WebDataBinder(new StatusForm(), "statusForm");
        WebDataBinder reopenBinder = new WebDataBinder(new ReopenForm(), "reopenForm");
        WebDataBinder rateBinder = new WebDataBinder(new RateForm(), "rateForm");

        controller.bindStatusAndNoteOnly(statusBinder);
        controller.bindReopenReasonOnly(reopenBinder);
        controller.bindRatingAndCommentOnly(rateBinder);

        assertThat(statusBinder.getAllowedFields()).containsExactly("toStatus", "note");
        assertThat(reopenBinder.getAllowedFields()).containsExactly("reason");
        assertThat(rateBinder.getAllowedFields()).containsExactly("rating", "comment");
        assertThat(rateBinder.getBindingErrorProcessor()).isExactlyInstanceOf(ChoiceErrorProcessor.class);
    }

    @Test
    void theFormsHaveNoFieldForAnAssigneeAStatusOfTheirOwnOrAnId() {
        assertThat(StatusForm.class.getDeclaredFields()).extracting(f -> f.getName())
                .filteredOn(name -> !name.equals(name.toUpperCase()) && !name.equals("serialVersionUID"))
                .containsExactlyInAnyOrder("toStatus", "note");
        assertThat(ReopenForm.class.getDeclaredFields()).extracting(f -> f.getName())
                .filteredOn(name -> !name.equals(name.toUpperCase()) && !name.equals("serialVersionUID"))
                .containsExactly("reason");
        assertThat(RateForm.class.getDeclaredFields()).extracting(f -> f.getName())
                .filteredOn(name -> !name.equals(name.toUpperCase()) && !name.equals("serialVersionUID"))
                .containsExactlyInAnyOrder("rating", "comment");
    }

    // ---- confirm ----

    @Test
    void theReporterConfirmsAndGoesBackToTheTicket() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/confirm"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 was closed. Thank you for confirming the fix."));

        verify(statusService).confirm(USER, 7, IP);
    }

    @Test
    void aConfirmOnATicketThatIsNotResolvedComesBackAsAnErrorMessage() throws Exception {
        doThrow(new TicketStateException("This change is not allowed for an In progress ticket."))
                .when(statusService).confirm(USER, 7, IP);

        mvc.perform(postAs(USER, "/tickets/7/confirm"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This change is not allowed for an In progress ticket."))
                .andExpect(flash().attribute("success", nullValue()));
    }

    // ---- reopen ----

    @Test
    void theReporterReopensWithAReason() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", "  " + REASON + "\r\n"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 was reopened."));

        verify(statusService).reopen(USER, 7, REASON, IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "     ", "\r\n"})
    void aReopenWithoutAReasonGoesBackWithOneMessage(String reason) throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", reason))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(fieldMessages(result, "reopenForm", "reason"))
                .containsExactly("Tell us why the problem is not fixed.");
        theServiceWasNeverCalled();
    }

    @Test
    void aReopenWithNoReasonParameterGetsTheSameMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/reopen"))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(fieldMessages(result, "reopenForm", "reason"))
                .containsExactly("Tell us why the problem is not fixed.");
    }

    @Test
    void aReasonThatIsTooShortOrTooLongGetsTheLengthMessage() throws Exception {
        MvcResult tooShort = mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", "  no  ")).andReturn();
        MvcResult tooLong = mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", "x".repeat(501)))
                .andReturn();

        assertThat(fieldMessages(tooShort, "reopenForm", "reason")).containsExactly("Use 5 to 500 characters.");
        assertThat(fieldMessages(tooLong, "reopenForm", "reason")).containsExactly("Use 5 to 500 characters.");
        theServiceWasNeverCalled();
    }

    @Test
    void theFormThatGoesBackKeepsWhatWasTyped() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", "no")).andReturn();

        assertThat(((ReopenForm) result.getFlashMap().get("reopenForm")).getReason()).isEqualTo("no");
    }

    @Test
    void aReopenTheServiceRefusesComesBackAsAnErrorMessage() throws Exception {
        doThrow(new TicketStateException("This change is not allowed for a Closed ticket."))
                .when(statusService).reopen(USER, 7, REASON, IP);

        mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", REASON))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This change is not allowed for a Closed ticket."));
    }

    // ---- rate ----

    @Test
    void theReporterRatesWithAComment() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", "4").param("comment", " Quick and friendly. "))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Thank you. Your rating for ticket #7 was saved."));

        verify(statusService).rate(USER, 7, 4, "Quick and friendly.", IP);
    }

    @Test
    void aRatingWithoutACommentSendsNull() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", "5").param("comment", "   "))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(statusService).rate(USER, 7, 5, null, IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "6", "-1", "abc", "4.5", "", "1e1", "99999999999999999999"})
    void aRatingThatIsNotOneToFiveShowsOneMessageAndNeverTheConversionError(String rating) throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", rating))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(fieldMessages(result, "rateForm", "rating")).containsExactly("Choose a rating from 1 to 5.");
        verify(statusService, never()).rate(any(), anyLong(), anyInt(), any(), any());
    }

    @Test
    void aMissingRatingShowsTheSameMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/rate").param("comment", "Thanks")).andReturn();

        assertThat(fieldMessages(result, "rateForm", "rating")).containsExactly("Choose a rating from 1 to 5.");
        theServiceWasNeverCalled();
    }

    @Test
    void aTamperedRatingIsNotEchoedBackIntoTheForm() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", "<script>alert(1)</script>"))
                .andReturn();

        BindingResult errors = (BindingResult) result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + "rateForm");
        assertThat(errors.getFieldError("rating").getRejectedValue()).isNull();
        assertThat(((RateForm) result.getFlashMap().get("rateForm")).getRating()).isNull();
    }

    @Test
    void aRatingCommentLongerThanFiveHundredCharactersIsRefused() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", "3")
                .param("comment", "x".repeat(501))).andReturn();

        assertThat(fieldMessages(result, "rateForm", "comment"))
                .containsExactly("Keep the comment to 500 characters or fewer.");
        theServiceWasNeverCalled();
    }

    @Test
    void aSecondRatingComesBackAsAnErrorMessage() throws Exception {
        doThrow(new TicketStateException("This ticket has already been rated."))
                .when(statusService).rate(USER, 7, 2, null, IP);

        mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", "2"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This ticket has already been rated."))
                .andExpect(flash().attribute("success", nullValue()));
    }
}
