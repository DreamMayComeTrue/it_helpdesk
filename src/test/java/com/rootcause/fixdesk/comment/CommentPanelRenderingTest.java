package com.rootcause.fixdesk.comment;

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

/**
 * The ticket page with Module 5's panel on it: the real TicketController, CommentController,
 * CommentTicketPanel and templates (ticket/detail.html and comment/ticket-panel.html), with
 * mocked services. Shows the thread, who gets the form, that comment text is escaped, and
 * that a form with errors comes back on the ticket page.
 */
@WebMvcTest(controllers = {TicketController.class, CommentController.class})
@Import(CommentTicketPanel.class)
class CommentPanelRenderingTest {

    private static final String IP = "127.0.0.1";
    private static final String SCRIPT = "<script>alert(1)</script>";
    private static final String ESCAPED_SCRIPT = "&lt;script&gt;alert(1)&lt;/script&gt;";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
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

    // ---- fixtures ----

    private static TicketView ticketView(String status) {
        return new TicketView(7, "Projector will not turn on", "The projector shows no light.", status, "PENDING",
                "NONE", "Projector / AV", "Lecture Room 1", "Block A", false, null, "Aina", "Farid", false, true,
                CREATED, CREATED, false, false, false, "07-555 0100");
    }

    private static List<CommentView> twoComments() {
        return List.of(
                new CommentView(1, "Aina Zulkifli", "USER", "It is still dark.", CREATED.plusMinutes(5)),
                new CommentView(2, "Farid Rahman", "TECHNICIAN", "On my way with a new lamp.",
                        CREATED.plusMinutes(9)));
    }

    private void ticketPageFor(SessionUser viewer, String status, CommentPanel panel) {
        when(ticketService.get(viewer, 7, IP)).thenReturn(ticketView(status));
        when(commentService.panel(viewer, 7, IP)).thenReturn(panel);
    }

    private String page(SessionUser viewer) throws Exception {
        return mvc.perform(get("/tickets/7").session(session(viewer)))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andReturn().getResponse().getContentAsString();
    }

    /** The comment section of the page only. */
    private static String section(String html) {
        int from = html.indexOf("id=\"ticket-comments\"");
        assertThat(from).as("the page has the comment section").isGreaterThanOrEqualTo(0);
        return html.substring(from, html.indexOf("</section>", from));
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

    // ---- the thread, for each of the three who may post ----

    @Test
    void theReporterSeesTheThreadOldestFirstAndTheForm() throws Exception {
        ticketPageFor(USER, "IN_PROGRESS", new CommentPanel(7, twoComments(), true, null));

        String comments = section(page(USER));

        assertThat(comments).contains("<h2 class=\"h5\">Comments</h2>").contains("id=\"comment-thread\"")
                .contains(">Aina Zulkifli</span>").contains(">User</span>").contains("1 Dec 2026, 09:05")
                .contains("style=\"white-space: pre-wrap\">It is still dark.</p>")
                .contains(">Farid Rahman</span>").contains(">Technician</span>").contains("1 Dec 2026, 09:09")
                .contains(">On my way with a new lamp.</p>");
        assertThat(comments.indexOf("It is still dark.")).isLessThan(comments.indexOf("On my way with a new lamp."));
        assertThat(count(comments, "<li class=\"list-group-item px-0\">")).isEqualTo(2);
        assertThat(comments).contains("id=\"comment-form\"").contains("action=\"/tickets/7/comments\"")
                .contains("method=\"post\"").contains("name=\"_csrf\" value=\"" + TOKEN + "\"")
                .contains("Post comment");
        assertThat(tagWith(comments, "id=\"comment-body\"")).startsWith("<textarea").contains("name=\"body\"")
                .contains("maxlength=\"2000\"").contains("required").doesNotContain("is-invalid");
        assertThat(comments).doesNotContain("No comments yet.").doesNotContain("Comments will appear here.")
                .doesNotContain("id=\"comments-closed\"").doesNotContain("id=\"comments-read-only\"");
        verify(commentService).panel(USER, 7, IP);
    }

    @Test
    void theAssignedTechnicianSeesTheThreadAndTheForm() throws Exception {
        ticketPageFor(TECH, "IN_PROGRESS", new CommentPanel(7, twoComments(), true, null));

        String comments = section(page(TECH));

        assertThat(comments).contains("It is still dark.").contains("On my way with a new lamp.")
                .contains("id=\"comment-form\"").contains("action=\"/tickets/7/comments\"")
                .contains("name=\"_csrf\" value=\"" + TOKEN + "\"");
        verify(commentService).panel(TECH, 7, IP);
    }

    @Test
    void anAdminSeesTheThreadAndTheForm() throws Exception {
        ticketPageFor(ADMIN, "IN_PROGRESS", new CommentPanel(7, List.of(
                new CommentView(3, "Noraini Hassan", "ADMIN", "A new lamp is ordered.", CREATED.plusHours(1))),
                true, null));

        String comments = section(page(ADMIN));

        assertThat(comments).contains(">Noraini Hassan</span>").contains(">Admin</span>")
                .contains("1 Dec 2026, 10:00").contains("A new lamp is ordered.")
                .contains("id=\"comment-form\"").contains("action=\"/tickets/7/comments\"");
        verify(commentService).panel(ADMIN, 7, IP);
    }

    @Test
    void aTicketWithoutCommentsSaysSoAndStillOffersTheForm() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, List.of(), true, null));

        String comments = section(page(USER));

        assertThat(comments).contains("No comments yet.").contains("id=\"comment-form\"");
        assertThat(comments).doesNotContain("id=\"comments\"").doesNotContain("<li");
    }

    // ---- who gets no form ----

    @Test
    void aTechnicianWhoMayOnlyViewSeesTheThreadAndAFixedSentenceInsteadOfTheForm() throws Exception {
        ticketPageFor(TECH, "OPEN", new CommentPanel(7, twoComments(), false, "not yours"));

        String comments = section(page(TECH));

        assertThat(comments).contains("It is still dark.")
                .contains("Only the reporter, the assigned technician and admins can comment on this ticket.");
        assertThat(comments).doesNotContain("id=\"comment-form\"").doesNotContain("/tickets/7/comments")
                .doesNotContain("<textarea").doesNotContain("Post comment").doesNotContain("id=\"comments-closed\"");
    }

    @Test
    void aClosedTicketShowsTheThreadAndSaysThatNoCommentsAreAccepted() throws Exception {
        ticketPageFor(USER, "CLOSED", new CommentPanel(7, twoComments(), false, "closed"));

        String comments = section(page(USER));

        assertThat(comments).contains("On my way with a new lamp.")
                .contains("This ticket is closed, so new comments are not accepted.");
        assertThat(comments).doesNotContain("id=\"comment-form\"").doesNotContain("/tickets/7/comments")
                .doesNotContain("<textarea").doesNotContain("id=\"comments-read-only\"");
    }

    @Test
    void theReasonCodeItselfIsNeverPrinted() throws Exception {
        ticketPageFor(TECH, "OPEN", new CommentPanel(7, List.of(), false, "not yours"));

        assertThat(section(page(TECH))).doesNotContain("not yours");
    }

    @Test
    void thereIsNoControlForInternalNotes() throws Exception {
        // Every comment is visible to everyone who may open the ticket, and the page says so.
        ticketPageFor(ADMIN, "IN_PROGRESS", new CommentPanel(7, twoComments(), true, null));

        String comments = section(page(ADMIN));

        assertThat(comments).contains("Everyone who can open this ticket sees your comment.");
        assertThat(comments).doesNotContainIgnoringCase("internal").doesNotContain("type=\"checkbox\"")
                .doesNotContain("<select");
        // One field and the token: nothing else is posted.
        assertThat(count(comments, "name=\"")).isEqualTo(2);
    }

    // ---- comment text is data ----

    @Test
    void aCommentWithMarkupIsShownAsTextWithItsLineBreaks() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, List.of(
                new CommentView(1, "<b>Aina</b>", "USER", "First line.\n" + SCRIPT, CREATED)), true, null));

        String html = page(USER);

        assertThat(html).contains("style=\"white-space: pre-wrap\">First line.\n" + ESCAPED_SCRIPT + "</p>")
                .contains("&lt;b&gt;Aina&lt;/b&gt;");
        assertThat(html).doesNotContain(SCRIPT).doesNotContain("<b>Aina</b>");
    }

    @Test
    void anUnknownRoleValueIsShownAsAFixedWord() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, List.of(
                new CommentView(1, "Aina", "<i>ROOT</i>", "Hello.", CREATED)), true, null));

        String html = page(USER);

        assertThat(html).contains(">Other</span>").doesNotContain("ROOT");
    }

    // ---- a form with errors comes back on the ticket page ----

    private String pageAfter(SessionUser viewer, MvcResult posted) throws Exception {
        return mvc.perform(get("/tickets/7").session(session(viewer)).flashAttrs(posted.getFlashMap()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void aBlankCommentComesBackWithTheMessageNextToTheField() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, twoComments(), true, null));

        MvcResult posted = mvc.perform(post("/tickets/7/comments").session(session(USER)).param("_csrf", TOKEN)
                        .param("body", "   "))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        String comments = section(pageAfter(USER, posted));

        assertThat(comments).contains("<div class=\"invalid-feedback\">Write a comment before posting.</div>");
        assertThat(tagWith(comments, "id=\"comment-body\"")).contains("is-invalid");
        // The message sits right after the field, before the hint and the button.
        assertThat(comments.indexOf("id=\"comment-body\"")).isLessThan(comments.indexOf("Write a comment before"));
        assertThat(comments.indexOf("Write a comment before")).isLessThan(comments.indexOf("Post comment"));
        verify(commentService, never()).add(any(), anyLong(), any(), any());
    }

    @Test
    void aCommentThatIsTooLongComesBackWithTheMessageAndWhatWasTypedEscaped() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, List.of(), true, null));
        String typed = SCRIPT + "x".repeat(2001);

        MvcResult posted = mvc.perform(post("/tickets/7/comments").session(session(USER)).param("_csrf", TOKEN)
                        .param("body", typed))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        String html = pageAfter(USER, posted);

        // The first 2000 characters of what was typed come back, the rest is not kept.
        int kept = CommentForm.BODY_MAX - SCRIPT.length();
        assertThat(html).contains("A comment can be at most 2000 characters.")
                .contains(ESCAPED_SCRIPT + "x".repeat(kept) + "</textarea>");
        assertThat(html).doesNotContain(SCRIPT).doesNotContain("x".repeat(kept + 1));
        verify(commentService, never()).add(any(), anyLong(), any(), any());
    }

    @Test
    void aCommentOf100000CharactersComesBackAsItsFirst2000WithTheMessageNextToTheField() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, List.of(), true, null));
        String typed = "Start of the text. " + "x".repeat(100_000);

        MvcResult posted = mvc.perform(post("/tickets/7/comments").session(session(USER)).param("_csrf", TOKEN)
                        .param("body", typed))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        String comments = section(pageAfter(USER, posted));

        assertThat(comments)
                .contains("<div class=\"invalid-feedback\">A comment can be at most 2000 characters.</div>")
                .contains(">" + typed.substring(0, CommentForm.BODY_MAX) + "</textarea>");
        assertThat(tagWith(comments, "id=\"comment-body\"")).contains("is-invalid");
        // The whole section is a little more than the 2000 characters it gives back.
        assertThat(comments.length()).isLessThan(5_000);
        verify(commentService, never()).add(any(), anyLong(), any(), any());
    }

    @Test
    void aPostedCommentLeavesAnEmptyFormAndTheSuccessMessageOnThePage() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, twoComments(), true, null));

        MvcResult posted = mvc.perform(post("/tickets/7/comments").session(session(USER)).param("_csrf", TOKEN)
                        .param("body", "Thank you."))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();
        String html = pageAfter(USER, posted);

        assertThat(html).contains("<div class=\"alert alert-success\" role=\"status\">Your comment was posted.</div>");
        assertThat(section(html)).contains("></textarea>").doesNotContain("is-invalid");
        verify(commentService).add(USER, 7, "Thank you.", IP);
    }

    // ---- who gets a panel at all ----

    @Test
    void aViewerTheCommentServiceRefusesGetsThe403PageAndNoThread() throws Exception {
        when(ticketService.get(TECH, 7, IP)).thenReturn(ticketView("IN_PROGRESS"));
        when(commentService.panel(TECH, 7, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/7").session(session(TECH)))
                .andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("comment-thread"))))
                .andExpect(content().string(not(containsString("Projector will not turn on"))));
    }

    @Test
    void thePanelIsNeverAskedForWhenTheTicketServiceRefusesTheViewer() throws Exception {
        when(ticketService.get(USER, 8, IP)).thenThrow(new ForbiddenException("No access to this ticket"));

        mvc.perform(get("/tickets/8").session(session(USER))).andExpect(status().isForbidden());

        verify(commentService, never()).panel(any(), anyLong(), any());
    }

    @Test
    void thePanelPutsItsViewAndAnEmptyFormInTheModel() throws Exception {
        CommentPanel panel = new CommentPanel(7, List.of(), true, null);
        ticketPageFor(USER, "OPEN", panel);

        mvc.perform(get("/tickets/7").session(session(USER)))
                .andExpect(model().attribute("commentPanel", panel))
                .andExpect(model().attributeExists("commentForm", "cancelForm"))
                .andExpect(model().attributeDoesNotExist("workflowPanel", "triagePanel", "layoutBadge"));
    }

    @Test
    void theOtherPartsOfTheTicketPageAreStillThere() throws Exception {
        ticketPageFor(USER, "OPEN", new CommentPanel(7, twoComments(), true, null));

        String html = page(USER);

        assertThat(html).contains("Projector will not turn on").contains("id=\"ticket-description\"")
                .contains("id=\"ticket-timeline\"").contains("Status history will appear here.")
                .contains("id=\"ticket-actions\"").contains("Back to My Tickets");
        // The comment form and the log-out form of the layout each carry the token.
        assertThat(count(html, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(2);
    }
}
