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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;

/** Posting a comment through MockMvc: real interceptors, mocked CommentService. */
@WebMvcTest(controllers = CommentController.class)
class CommentControllerTest {

    private static final String IP = "127.0.0.1";
    private static final String BODY = "I tried the other remote and it still shows nothing.";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CommentService commentService;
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

    /** The messages of the body field of the form that went back to the ticket page with the redirect. */
    private static List<String> bodyMessages(MvcResult result) {
        Object errors = result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + "commentForm");
        assertThat(errors).as("the errors of the comment form travel with the redirect")
                .isInstanceOf(BindingResult.class);
        assertThat(result.getFlashMap().get("commentForm")).as("the form travels with them")
                .isInstanceOf(CommentForm.class);
        return ((BindingResult) errors).getFieldErrors("body").stream().map(FieldError::getDefaultMessage).toList();
    }

    /** A post with a field error: the service checks who may comment, and nothing is saved. */
    private void onlyTheRightToCommentWasChecked(SessionUser who, long ticketId) {
        verify(commentService).requireMayComment(who, ticketId, IP);
        verifyNoMoreInteractions(commentService);
    }

    // ---- a valid comment ----

    @Test
    void aCommentGoesToTheServiceWithTheSessionUserAndThePathIdAndBackToTheTicket() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", BODY))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Your comment was posted."))
                .andExpect(flash().attribute("error", nullValue()));

        verify(commentService).add(USER, 7, BODY, IP);
    }

    @Test
    void everyRoleReachesTheServiceWhichDecidesWhoMayPost() throws Exception {
        // RoleGuard has no rule for this route: the reporter, the assignee and an admin all post here.
        mvc.perform(postAs(TECH, "/tickets/7/comments").param("body", BODY)).andExpect(redirectedUrl("/tickets/7"));
        mvc.perform(postAs(ADMIN, "/tickets/7/comments").param("body", BODY)).andExpect(redirectedUrl("/tickets/7"));

        verify(commentService).add(TECH, 7, BODY, IP);
        verify(commentService).add(ADMIN, 7, BODY, IP);
    }

    @Test
    void theTextIsTrimmedAndItsLineBreaksCountAsTheBrowserCountsThem() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", "  First line.\r\nSecond line.  "))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(commentService).add(USER, 7, "First line.\nSecond line.", IP);
    }

    @Test
    void aCommentOf2000CharactersWithLineBreaksIsNotRefusedForItsLength() throws Exception {
        // 1000 lines of one character: 1999 characters for the browser, 2998 with CR LF.
        String typed = "a\r\n".repeat(999) + "a";

        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", typed))
                .andExpect(flash().attribute("success", "Your comment was posted."));

        verify(commentService).add(USER, 7, "a\n".repeat(999) + "a", IP);
    }

    @Test
    void onlyTheBodyIsBoundFromTheRequest() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", BODY)
                        .param("ticketId", "8").param("userId", "1").param("authorName", "Admin")
                        .param("id", "99").param("createdAt", "2020-01-01T00:00:00"))
                .andExpect(redirectedUrl("/tickets/7"));

        // The ticket is the one in the URL and the author is the session user, whatever else was sent.
        verify(commentService).add(USER, 7, BODY, IP);
    }

    // ---- field errors go back to the ticket page ----

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\r\n \r\n"})
    void aBlankCommentGoesBackWithTheFieldMessageAndIsNeverSaved(String body) throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", body))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(bodyMessages(result)).containsExactly("Write a comment before posting.");
        onlyTheRightToCommentWasChecked(USER, 7);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u00A0", "\u3000", "\u200B", "\uFEFF", "\u00A0\u3000\u200B", " \u00A0\r\n\u200B\t"})
    void aCommentOfOnlyUnicodeSpacesGoesBackWithTheFieldMessageAndIsNeverSaved(String body) throws Exception {
        // No-break, ideographic and zero-width spaces: nothing a person could read.
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", body))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(bodyMessages(result)).containsExactly("Write a comment before posting.");
        onlyTheRightToCommentWasChecked(USER, 7);
    }

    @Test
    void unicodeSpacesAroundACommentAreRemovedAndTheOnesInsideItAreKept() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", "\u00A0\u3000Still\u00A0dark.\u200B\r\n"))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Your comment was posted."));

        verify(commentService).add(USER, 7, "Still\u00A0dark.", IP);
    }

    @Test
    void aPostWithoutABodyParameterIsABlankComment() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments"))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(bodyMessages(result)).containsExactly("Write a comment before posting.");
        onlyTheRightToCommentWasChecked(USER, 7);
    }

    @Test
    void aCommentOf2001CharactersGoesBackWithTheLengthMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", "x".repeat(2001)))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(bodyMessages(result)).containsExactly("A comment can be at most 2000 characters.");
        // One character too many: what goes back is cut to what a comment may hold.
        assertThat(flashedBody(result)).isEqualTo("x".repeat(2000));
        assertThat(rejectedBody(result)).isEqualTo("x".repeat(2000));
        onlyTheRightToCommentWasChecked(USER, 7);
    }

    // ---- a text of any length can be posted; what waits in the session is short ----

    /** The text of the form that travels with the redirect. */
    private static String flashedBody(MvcResult result) {
        return ((CommentForm) result.getFlashMap().get("commentForm")).getBody();
    }

    /** The text the errors hold for the field: this is what the ticket page writes back into the textarea. */
    private static String rejectedBody(MvcResult result) {
        BindingResult errors = (BindingResult) result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + "commentForm");
        Object rejected = errors.getFieldError("body").getRejectedValue();
        assertThat(errors.getFieldValue("body")).isEqualTo(rejected);
        return (String) rejected;
    }

    /** Every attribute of the redirect as the session would write it out, in bytes. */
    private static int flashSizeInBytes(MvcResult result) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(bytes)) {
            out.writeObject(new java.util.HashMap<>(result.getFlashMap()));
        }
        return bytes.size();
    }

    @Test
    void aCommentOf100000CharactersGoesBackCutToTheMaximumWithTheLengthMessage() throws Exception {
        String typed = "Start of the text. " + "x".repeat(100_000);

        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", typed))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", nullValue()))
                .andReturn();

        assertThat(bodyMessages(result)).containsExactly("A comment can be at most 2000 characters.");
        assertThat(flashedBody(result)).hasSize(CommentForm.BODY_MAX).isEqualTo(typed.substring(0, 2000));
        assertThat(rejectedBody(result)).hasSize(CommentForm.BODY_MAX).isEqualTo(typed.substring(0, 2000));
        onlyTheRightToCommentWasChecked(USER, 7);
    }

    @Test
    void nothingThatTravelsWithTheRedirectHoldsTheWholeOfAnOversizedComment() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", "x".repeat(100_000)))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        // The form, its errors and what the errors remember of the field: a few thousand bytes, not 100 000.
        assertThat(flashSizeInBytes(result)).isLessThan(20_000);
        BindingResult errors = (BindingResult) result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + "commentForm");
        assertThat(errors.getTarget()).isSameAs(result.getFlashMap().get("commentForm"));
        assertThat(errors.getAllErrors()).hasSize(1);
        // The errors are plain ones: nothing behind them keeps the object that was validated.
        assertThat(errors.getFieldError("body").getClass()).isEqualTo(FieldError.class);
    }

    @Test
    void theCutNeverSplitsACharacterOutsideTheBasicPlane() throws Exception {
        String emoji = "😀";
        // The pair sits on chars 2000 and 2001: it does not fit, so the text is one char shorter.
        MvcResult across = mvc.perform(postAs(USER, "/tickets/7/comments")
                        .param("body", "x".repeat(1999) + emoji + "y".repeat(50)))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        // The pair sits on chars 1999 and 2000: it fits whole.
        MvcResult inside = mvc.perform(postAs(USER, "/tickets/7/comments")
                        .param("body", "x".repeat(1998) + emoji + "y".repeat(50)))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(flashedBody(across)).isEqualTo("x".repeat(1999));
        assertThat(rejectedBody(across)).isEqualTo("x".repeat(1999));
        assertThat(flashedBody(inside)).isEqualTo("x".repeat(1998) + emoji);
        assertThat(rejectedBody(inside)).isEqualTo("x".repeat(1998) + emoji);
        assertThat(bodyMessages(across)).containsExactly("A comment can be at most 2000 characters.");
        assertThat(bodyMessages(inside)).containsExactly("A comment can be at most 2000 characters.");
    }

    @Test
    void theCutLeavesAShortTextAndNoTextAsTheyAre() {
        assertThat(CommentController.cut(null)).isNull();
        assertThat(CommentController.cut("")).isEmpty();
        assertThat(CommentController.cut(BODY)).isSameAs(BODY);
        String full = "x".repeat(CommentForm.BODY_MAX);
        assertThat(CommentController.cut(full)).isSameAs(full);
        assertThat(CommentController.cut(full + "y")).isEqualTo(full);
        // Half a pair that was posted alone is not a pair: it is cut like any other char.
        assertThat(CommentController.cut("x".repeat(1999) + "\uD83D" + "y")).isEqualTo("x".repeat(1999) + "\uD83D");
    }

    @Test
    void aBlankCommentStillGoesBackWithNoTextAndItsOneMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", "   "))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(bodyMessages(result)).containsExactly("Write a comment before posting.");
        assertThat(flashedBody(result)).isNull();
        assertThat(rejectedBody(result)).isNull();
    }

    // ---- who may comment is decided before anything is said about the text ----

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\u00A0"})
    void aStrangerWithAnEmptyCommentGetsThe403PageAndNeverAFieldMessage(String body) throws Exception {
        doThrow(new ForbiddenException("No access to this ticket"))
                .when(commentService).requireMayComment(USER, 8, IP);

        MvcResult result = mvc.perform(postAs(USER, "/tickets/8/comments").param("body", body))
                .andExpect(status().isForbidden()).andReturn();

        assertThat(result.getFlashMap().isEmpty()).isTrue();
        verify(commentService).requireMayComment(USER, 8, IP);
        verify(commentService, never()).add(any(), anyLong(), any(), any());
    }

    @Test
    void aStrangerWithATooLongCommentGetsThe403PageToo() throws Exception {
        doThrow(new ForbiddenException("No access to this ticket"))
                .when(commentService).requireMayComment(USER, 8, IP);

        mvc.perform(postAs(USER, "/tickets/8/comments").param("body", "x".repeat(2001)))
                .andExpect(status().isForbidden());

        verify(commentService, never()).add(any(), anyLong(), any(), any());
    }

    @Test
    void anInvalidCommentOnATicketThatDoesNotExistIsThe404Page() throws Exception {
        doThrow(new NotFoundException("Ticket not found")).when(commentService).requireMayComment(USER, 999, IP);

        mvc.perform(postAs(USER, "/tickets/999/comments").param("body", "")).andExpect(status().isNotFound());
    }

    @Test
    void anInvalidCommentOnAClosedTicketGoesBackWithTheClosedSentenceAndNoFieldMessage() throws Exception {
        doThrow(new CommentRefusedException(CommentRefusedException.TICKET_CLOSED))
                .when(commentService).requireMayComment(USER, 7, IP);

        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/comments").param("body", ""))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This ticket is closed, so new comments are not accepted."))
                .andReturn();

        assertThat(result.getFlashMap().containsKey("commentForm")).isFalse();
        verify(commentService, never()).add(any(), anyLong(), any(), any());
    }

    // ---- what the service refuses ----

    @Test
    void aStrangerGetsThe403Page() throws Exception {
        when(commentService.add(USER, 8, BODY, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(postAs(USER, "/tickets/8/comments").param("body", BODY)).andExpect(status().isForbidden());
    }

    @Test
    void aTicketThatDoesNotExistIsThe404Page() throws Exception {
        when(commentService.add(USER, 999, BODY, IP)).thenThrow(new NotFoundException("Ticket not found"));

        mvc.perform(postAs(USER, "/tickets/999/comments").param("body", BODY)).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"This ticket is closed, so new comments are not accepted.",
            "You are posting too fast. Wait a minute and try again."})
    void aRefusedCommentGoesBackToTheTicketWithTheFixedSentence(String sentence) throws Exception {
        when(commentService.add(USER, 7, BODY, IP)).thenThrow(new CommentRefusedException(sentence));

        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", BODY))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", sentence))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @Test
    void aBodyTheServiceRefusesGoesBackWithAFixedMessageAndNotTheExceptionText() throws Exception {
        when(commentService.add(any(), anyLong(), any(), any()))
                .thenThrow(new IllegalArgumentException("internal detail"));

        mvc.perform(postAs(USER, "/tickets/7/comments").param("body", BODY))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error",
                        "Your comment could not be saved. Check the form and try again."));
    }

    // ---- session, CSRF, method, path ----

    @Test
    void aPostWithoutTheCsrfTokenIsRefusedBeforeTheServiceIsReached() throws Exception {
        mvc.perform(post("/tickets/7/comments").session(session(USER)).param("body", BODY))
                .andExpect(status().isForbidden());
        mvc.perform(post("/tickets/7/comments").session(session(USER)).param("_csrf", "wrong-token")
                        .param("body", BODY))
                .andExpect(status().isForbidden());

        verify(auditService, org.mockito.Mockito.times(2)).log(eq(USER.id()), eq("CSRF_REJECTED"), any(), any(),
                any(), anyString());
        verifyNoInteractions(commentService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(post("/tickets/7/comments").param("_csrf", TOKEN).param("body", BODY))
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(commentService);
    }

    @Test
    void theRouteAnswersToPostOnly() throws Exception {
        mvc.perform(get("/tickets/7/comments").session(session(USER))).andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(commentService);
    }

    @Test
    void aTicketIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(postAs(USER, "/tickets/abc/comments").param("body", BODY)).andExpect(status().isBadRequest());

        verifyNoInteractions(commentService);
    }
}
