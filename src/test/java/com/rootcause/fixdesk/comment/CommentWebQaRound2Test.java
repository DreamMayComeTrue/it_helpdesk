package com.rootcause.fixdesk.comment;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.LongStream;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.validation.BindingResult;

/** Second review round on the Module 5 pages: Unicode trimming at the limits, and the alerts page at its edges. */
@WebMvcTest(controllers = {CommentController.class, AlertController.class})
class CommentWebQaRound2Test {

    private static final String IP = "127.0.0.1";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CommentService commentService;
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

    // ---- the comment body ----

    @Test
    void twoThousandCharactersBetweenUnicodeSpacesPassAndReachTheServiceTrimmed() throws Exception {
        String full = "a".repeat(CommentForm.BODY_MAX);

        mvc.perform(post("/tickets/5/comments").session(session(USER)).param("_csrf", TOKEN)
                        .param("body", " 　" + full + "​"))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("success", CommentController.POSTED));

        verify(commentService).add(USER, 5L, full, IP);
    }

    @Test
    void twoThousandAndOneCharactersBetweenUnicodeSpacesGetTheLengthMessage() throws Exception {
        BindingResult errors = (BindingResult) mvc.perform(post("/tickets/5/comments").session(session(USER))
                        .param("_csrf", TOKEN).param("body", " " + "a".repeat(CommentForm.BODY_MAX + 1) + " "))
                .andExpect(redirectedUrl("/tickets/5"))
                .andReturn().getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + CommentController.COMMENT_FORM);

        assertThat(errors.getFieldError("body").getDefaultMessage()).isEqualTo(CommentForm.BODY_TOO_LONG);
        verify(commentService).requireMayComment(USER, 5L, IP);
        verify(commentService, never()).add(eq(USER), anyLong(), anyString(), anyString());
    }

    @Test
    void aCommentOfUnicodeSpacesAndWindowsLineBreaksIsTheRequiredMessageOnly() throws Exception {
        BindingResult errors = (BindingResult) mvc.perform(post("/tickets/5/comments").session(session(USER))
                        .param("_csrf", TOKEN).param("body", " \r\n　\r\n​"))
                .andExpect(redirectedUrl("/tickets/5"))
                .andReturn().getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + CommentController.COMMENT_FORM);

        assertThat(errors.getFieldErrors("body")).hasSize(1);
        assertThat(errors.getFieldError("body").getDefaultMessage()).isEqualTo(CommentForm.BODY_REQUIRED);
    }

    // ---- the alerts page ----

    private static List<AlertRow> waitingRows(int n) {
        return LongStream.rangeClosed(1, n)
                .mapToObj(i -> new AlertRow(i, 1000 + i, "LIFE_SAFETY", 1, "IN_APP", NINE.plusMinutes(i), "Farid",
                        null, null, "OPEN", "Block A", "Lift"))
                .toList();
    }

    private String alertsPage() throws Exception {
        return mvc.perform(get("/alerts").session(session(TECH)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void oneMoreThanTheListHoldsIsSaidWithBothNumbers() throws Exception {
        when(escalationService.alerts(TECH, IP)).thenReturn(new AlertsView(waitingRows(200), List.of(), 1));

        String html = alertsPage();

        assertThat(html).contains("id=\"more-waiting-alerts\"").contains("<span>200</span> alerts")
                .contains("<span>1 more alert is waiting and appears here")
                .doesNotContain("more alerts are waiting");
        assertThat(count(html, "action=\"/alerts/")).isEqualTo(200);
    }

    @Test
    void aWaitingRowWithoutTimeOrNamesAndARecentRowAcknowledgedByAnUnknownPersonStillRender() throws Exception {
        AlertRow noTime = new AlertRow(4, 7, "ACCESS_CRITICAL", 1, "IN_APP", null, null, null, null, "IN_PROGRESS",
                "Block A", "Lift");
        AlertRow unknownLevel = new AlertRow(5, 8, "SOMETHING", 1, "IN_APP", NINE, null, NINE.plusMinutes(1), null,
                "CLOSED", "Block B", "Hall");
        when(escalationService.alerts(TECH, IP)).thenReturn(new AlertsView(List.of(noTime), List.of(unknownLevel)));

        String html = alertsPage();

        assertThat(html).contains("Nobody on duty").contains("Access critical").contains("Urgent")
                .contains("action=\"/alerts/4/ack\"").contains(">Staff</span>")
                .doesNotContain("more-waiting-alerts");
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }
}
