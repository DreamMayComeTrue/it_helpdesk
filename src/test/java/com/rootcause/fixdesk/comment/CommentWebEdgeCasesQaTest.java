package com.rootcause.fixdesk.comment;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Module 5 routes with unusual ids and text, through the real interceptors and templates. */
@WebMvcTest(controllers = {CommentController.class, NotificationController.class, AlertController.class})
class CommentWebEdgeCasesQaTest {

    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CommentService commentService;
    @MockitoBean
    private NotificationService notificationService;
    @MockitoBean
    private EscalationService escalationService;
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

    @ParameterizedTest
    @ValueSource(strings = {"/tickets/99999999999999999999/comments", "/tickets/1.5/comments",
            "/tickets/%20/comments"})
    void anIdThatIsNoLongIsABadRequestForAComment(String path) throws Exception {
        mvc.perform(postAs(USER, path).param("body", "hello")).andExpect(status().isBadRequest());
        verifyNoInteractions(commentService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/notifications/99999999999999999999/read", "/alerts/99999999999999999999/ack"})
    void anOverflowingIdIsABadRequestForReadAndAck(String path) throws Exception {
        mvc.perform(postAs(ADMIN, path)).andExpect(status().isBadRequest());
        verifyNoInteractions(notificationService, escalationService);
    }

    @Test
    void aNegativeTicketIdReachesTheServiceWhichAnswers404() throws Exception {
        when(commentService.add(any(), eq(-1L), anyString(), any())).thenThrow(new NotFoundException("x"));

        mvc.perform(postAs(USER, "/tickets/-1/comments").param("body", "hello")).andExpect(status().isNotFound());
    }

    @Test
    void aCommentOfEmojiIsPassedOnUnchangedAndTheBrowserGoesBackToTheTicket() throws Exception {
        String body = "Projector 😀 still dark 中文";

        mvc.perform(postAs(USER, "/tickets/5/comments").param("body", body))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("success", CommentController.POSTED));

        verify(commentService).add(USER, 5L, body, "127.0.0.1");
    }

    @Test
    void aCommentOfOnlyLineBreaksIsABlankFieldErrorAndIsNeverSaved() throws Exception {
        mvc.perform(postAs(USER, "/tickets/5/comments").param("body", "\r\n\r\n\n"))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attributeExists(CommentController.COMMENT_FORM));
        // Who may comment is checked first; nothing is saved.
        verify(commentService).requireMayComment(USER, 5L, "127.0.0.1");
        verifyNoMoreInteractions(commentService);
    }

    @Test
    void twoValuesForTheBodyAreJoinedNotDropped() throws Exception {
        mvc.perform(postAs(USER, "/tickets/5/comments").param("body", "a", "b"))
                .andExpect(redirectedUrl("/tickets/5"));
        // Spring joins repeated values with a comma; the service gets one string within the limit.
        verify(commentService).add(eq(USER), eq(5L), eq("a,b"), any());
    }

    @Test
    void theNotificationsPageAtTheCapWithHostileTextRendersEscaped() throws Exception {
        List<NotificationView> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) {
            rows.add(new NotificationView(i + 1, i % 2 == 0 ? null : (long) i, "<b>m" + i + "</b>", i % 3 == 0,
                    NINE));
        }
        when(notificationService.listMine(USER)).thenReturn(rows);

        String html = mvc.perform(get("/notifications").session(session(USER)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<b>m").contains("&lt;b&gt;m49&lt;/b&gt;");
        assertThat(html.split("Mark as read</button>", -1).length - 1).isEqualTo(33);
    }

    @Test
    void anAlertWithNobodyContactedAndNoAcknowledgerStillRenders() throws Exception {
        AlertRow waiting = new AlertRow(4, 9, "ACCESS_CRITICAL", 1, "IN_APP", NINE, null, null, null, "OPEN",
                "Block A", "Lift");
        AlertRow gone = new AlertRow(3, 8, "LIFE_SAFETY", 1, "IN_APP", NINE, null, NINE, null, "CLOSED",
                "Block B", "Stairs");
        when(escalationService.alerts(TECH, "127.0.0.1")).thenReturn(new AlertsView(List.of(waiting), List.of(gone)));

        String html = mvc.perform(get("/alerts").session(session(TECH)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Nobody on duty").contains("Staff").contains("/alerts/4/ack")
                .doesNotContain("/alerts/3/ack");
    }

    @Test
    void anAlertPageWithOnlyAcknowledgedRowsHasNoWaitingTableAndNoEmptyState() throws Exception {
        AlertRow done = new AlertRow(3, 8, "LIFE_SAFETY", 1, "IN_APP", NINE, "Farid", NINE, "Admin", "OPEN",
                "Block B", "Stairs");
        when(escalationService.alerts(ADMIN, "127.0.0.1")).thenReturn(new AlertsView(List.of(), List.of(done)));

        String html = mvc.perform(get("/alerts").session(session(ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("id=\"waiting-alerts\"").doesNotContain("No urgent alerts.")
                .contains("id=\"recent-alerts\"");
    }
}
