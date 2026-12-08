package com.rootcause.fixdesk.comment;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.config.ClockConfig;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.user.UserDao;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;

/**
 * A comment POST whose text is not valid, through the real controller and the real
 * comment service with mocked DAOs. Who may comment is decided, and a refusal is
 * audited, before anything is said about the text: somebody with no right to the
 * ticket gets the same answer whatever they typed.
 */
@WebMvcTest(controllers = CommentController.class)
@Import({CommentServiceImpl.class, CommentAttemptImpl.class, OwnershipChecker.class, ClockConfig.class})
class CommentAccessBeforeTextTest {

    private static final String IP = "127.0.0.1";
    private static final long TICKET_ID = 7;
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    /** Another user: not the reporter, not staff. */
    private static final SessionUser STRANGER = new SessionUser(11, "Daniel", Role.USER);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketDao ticketDao;
    @MockitoBean
    private CommentDao commentDao;
    @MockitoBean
    private UserDao userDao;
    @MockitoBean
    private NotificationService notificationService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, STRANGER, TECH, ADMIN);
    }

    /** Ticket 7, reported by the session user USER and assigned to nobody. */
    private void stored(String status) {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.of(new Ticket(TICKET_ID, "Title", "Description", 2, 4,
                null, USER.id(), null, status, "PENDING", null, null, "NONE", false, true, null, null, null, CREATED,
                CREATED, null, "Projector / AV", "Lecture Room 1", "Block A", "Aina", null)));
    }

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String body) {
        MockHttpServletRequestBuilder request = post("/tickets/7/comments").session(session(who))
                .param("_csrf", TOKEN);
        return body == null ? request : request.param("body", body);
    }

    private static List<String> bodyMessages(MvcResult result) {
        Object errors = result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + "commentForm");
        assertThat(errors).as("the errors of the comment form travel with the redirect")
                .isInstanceOf(BindingResult.class);
        return ((BindingResult) errors).getFieldErrors("body").stream().map(FieldError::getDefaultMessage).toList();
    }

    private void nothingWasSaved() {
        verify(commentDao, never()).insert(anyLong(), anyLong(), any());
        verifyNoInteractions(notificationService);
    }

    // ---- somebody with no right to the ticket ----

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\r\n", "\u00A0", "\u200B\u3000"})
    void aStrangerWithAnEmptyBodyGetsThe403PageAndTheAttemptIsAudited(String body) throws Exception {
        stored("OPEN");

        MvcResult result = mvc.perform(postAs(STRANGER, body)).andExpect(status().isForbidden()).andReturn();

        // The same audit row as for a post with text, and never a field message.
        verify(auditService).log(STRANGER.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comment", IP);
        assertThat(result.getFlashMap().isEmpty()).isTrue();
        nothingWasSaved();
    }

    @Test
    void aStrangerWithoutABodyParameterGetsThe403PageToo() throws Exception {
        stored("OPEN");

        mvc.perform(postAs(STRANGER, null)).andExpect(status().isForbidden());

        verify(auditService).log(STRANGER.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comment", IP);
    }

    @Test
    void aStrangerWithATooLongBodyGetsThe403PageAndTheAttemptIsAudited() throws Exception {
        stored("OPEN");

        mvc.perform(postAs(STRANGER, "x".repeat(2001))).andExpect(status().isForbidden());

        verify(auditService).log(STRANGER.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comment", IP);
        nothingWasSaved();
    }

    @Test
    void aStrangerGetsTheSameAnswerAndTheSameAuditRowWithAValidBody() throws Exception {
        stored("OPEN");

        mvc.perform(postAs(STRANGER, "Is this fixed yet?")).andExpect(status().isForbidden());

        verify(auditService).log(STRANGER.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comment", IP);
        nothingWasSaved();
    }

    @Test
    void aTechnicianWhoMayOnlyViewTheUnassignedTicketIsRefusedWithAnEmptyBodyToo() throws Exception {
        stored("OPEN");

        mvc.perform(postAs(TECH, "")).andExpect(status().isForbidden());

        verify(auditService).log(TECH.id(), "TICKET_ACCESS_DENIED", "TICKET", TICKET_ID, "comment", IP);
    }

    @Test
    void anEmptyBodyOnATicketThatDoesNotExistIsThe404PageForEveryone() throws Exception {
        when(ticketDao.findById(TICKET_ID)).thenReturn(Optional.empty());

        mvc.perform(postAs(STRANGER, "")).andExpect(status().isNotFound());
        mvc.perform(postAs(USER, "")).andExpect(status().isNotFound());
    }

    // ---- the reporter ----

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\u00A0"})
    void theReporterWithAnEmptyBodyStillGetsTheFieldMessage(String body) throws Exception {
        stored("OPEN");

        MvcResult result = mvc.perform(postAs(USER, body)).andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(bodyMessages(result)).containsExactly("Write a comment before posting.");
        // Nobody was refused, so nothing is audited, and nothing is locked, counted or saved.
        verifyNoInteractions(auditService, userDao, commentDao);
        nothingWasSaved();
    }

    @Test
    void theReporterWithATooLongBodyStillGetsTheLengthMessage() throws Exception {
        stored("IN_PROGRESS");

        MvcResult result = mvc.perform(postAs(USER, "x".repeat(2001))).andExpect(redirectedUrl("/tickets/7"))
                .andReturn();

        assertThat(bodyMessages(result)).containsExactly("A comment can be at most 2000 characters.");
        verifyNoInteractions(auditService);
    }

    @Test
    void anAdminWithAnEmptyBodyGetsTheFieldMessageToo() throws Exception {
        stored("OPEN");

        MvcResult result = mvc.perform(postAs(ADMIN, "")).andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(bodyMessages(result)).containsExactly("Write a comment before posting.");
    }

    @Test
    void theReporterWithAnEmptyBodyOnAClosedTicketIsToldThatItIsClosed() throws Exception {
        stored("CLOSED");

        MvcResult result = mvc.perform(postAs(USER, ""))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("error", "This ticket is closed, so new comments are not accepted."))
                .andReturn();

        assertThat(result.getFlashMap().containsKey("commentForm")).isFalse();
        verifyNoInteractions(auditService);
    }

    @Test
    void theReportersValidCommentIsStillSaved() throws Exception {
        stored("OPEN");
        when(commentDao.insert(TICKET_ID, USER.id(), "It is still dark.")).thenReturn(31L);

        mvc.perform(postAs(USER, "It is still dark."))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Your comment was posted."));

        verify(userDao).lockById(USER.id());
        verify(commentDao).insert(TICKET_ID, USER.id(), "It is still dark.");
        verify(auditService).log(USER.id(), "COMMENT_ADDED", "TICKET", TICKET_ID, "comment=31", IP);
    }
}
