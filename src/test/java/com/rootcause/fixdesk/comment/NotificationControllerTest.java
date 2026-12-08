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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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

/** The notifications page through MockMvc: real interceptors and templates, mocked NotificationService. */
@WebMvcTest(controllers = NotificationController.class)
class NotificationControllerTest {

    private static final String IP = "127.0.0.1";
    private static final String EMPTY_STATE = "You have no notifications.";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private NotificationService notificationService;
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

    private String page(SessionUser who) throws Exception {
        return mvc.perform(get("/notifications").session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name("comment/notifications"))
                .andReturn().getResponse().getContentAsString();
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    // ---- the list ----

    @Test
    void everyRoleGetsTheListTheServiceBuiltForThatPersonOnly() throws Exception {
        when(notificationService.listMine(USER)).thenReturn(List.of(
                new NotificationView(5, 7L, "Work has started on ticket #7.", false, NINE)));
        when(notificationService.listMine(TECH)).thenReturn(List.of(
                new NotificationView(6, 8L, "Ticket #8 was assigned to you.", false, NINE)));
        when(notificationService.listMine(ADMIN)).thenReturn(List.of());

        String user = page(USER);
        String technician = page(TECH);
        String admin = page(ADMIN);

        assertThat(user).contains("Work has started on ticket #7.").doesNotContain("Ticket #8 was assigned to you.");
        assertThat(technician).contains("Ticket #8 was assigned to you.").doesNotContain("Work has started");
        assertThat(admin).contains(EMPTY_STATE);
        verify(notificationService).listMine(USER);
        verify(notificationService).listMine(TECH);
        verify(notificationService).listMine(ADMIN);
    }

    @Test
    void aRowShowsTheMessageTheTimeTheTicketLinkAndAMarkAsReadFormWhileUnread() throws Exception {
        when(notificationService.listMine(USER)).thenReturn(List.of(
                new NotificationView(5, 7L, "Work has started on ticket #7.", false, NINE.plusHours(2)),
                new NotificationView(4, 7L, "Ticket #7 was assigned to a technician.", true, NINE)));

        String html = page(USER);
        String table = html.substring(html.indexOf("id=\"notifications\""), html.indexOf("</table>"));

        assertThat(table).contains("Message").contains("Time").contains("Ticket").contains("Status")
                .contains(">New</span>")
                .contains("<span class=\"fw-semibold\">Work has started on ticket #7.</span>")
                .contains("1 Dec 2026, 11:00").contains("<a href=\"/tickets/7\">Open ticket</a>")
                .contains("action=\"/notifications/5/read\"").contains("Mark as read")
                .contains("<span>Ticket #7 was assigned to a technician.</span>").contains("1 Dec 2026, 09:00")
                .contains(">Read</span>");
        // Newest first, as the service returned them; the read one has no form and no "New".
        assertThat(table.indexOf("Work has started")).isLessThan(table.indexOf("was assigned to a technician"));
        assertThat(table).doesNotContain("/notifications/4/read");
        assertThat(count(table, ">New</span>")).isEqualTo(1);
        assertThat(count(table, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(1);
        assertThat(html).contains("id=\"read-all-form\"").contains("action=\"/notifications/read-all\"")
                .contains("Mark all as read").doesNotContain(EMPTY_STATE);
        // Mark as read, mark all as read, and the log-out form of the layout.
        assertThat(count(html, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(3);
    }

    @Test
    void aNotificationWithoutATicketHasNoLink() throws Exception {
        when(notificationService.listMine(USER)).thenReturn(List.of(
                new NotificationView(9, null, "Welcome to FixDesk.", true, NINE)));

        String html = page(USER);

        assertThat(html).contains("Welcome to FixDesk.").doesNotContain("Open ticket");
    }

    @Test
    void withoutNotificationsThePageSaysSoAndShowsNoTableAndNoForm() throws Exception {
        when(notificationService.listMine(USER)).thenReturn(List.of());

        String html = page(USER);

        assertThat(html).contains("<h1 class=\"h3 mb-0\">Notifications</h1>").contains(EMPTY_STATE)
                .doesNotContain("<table").doesNotContain("id=\"read-all-form\"")
                .doesNotContain("/notifications/read-all");
        // Only the log-out form of the layout.
        assertThat(count(html, "<form")).isEqualTo(1);
    }

    @Test
    void aMessageWithMarkupIsShownAsText() throws Exception {
        // A person chose a name with markup in it: the comment notification carries that name.
        when(notificationService.listMine(USER)).thenReturn(List.of(new NotificationView(5, 7L,
                "<script>alert(1)</script> commented on ticket #7.", false, NINE)));

        String html = page(USER);

        assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt; commented on ticket #7.")
                .doesNotContain("<script>alert(1)</script>");
    }

    @Test
    void thePageLoadsNothingFromAnotherSite() throws Exception {
        when(notificationService.listMine(USER)).thenReturn(List.of(
                new NotificationView(5, 7L, "Work has started on ticket #7.", false, NINE)));

        assertThat(page(USER)).doesNotContain("http://").doesNotContain("https://").doesNotContain("src=\"//");
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/notifications")).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/notifications/5/read").param("_csrf", TOKEN)).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/notifications/read-all").param("_csrf", TOKEN)).andExpect(redirectedUrl("/login"));

        verify(notificationService, never()).listMine(any());
        verify(notificationService, never()).markRead(any(), anyLong(), any());
        verify(notificationService, never()).markAllRead(any(), any());
    }

    // ---- mark one as read ----

    @Test
    void markAsReadGoesToTheServiceWithTheSessionUserAndThePathIdAndBackToTheList() throws Exception {
        mvc.perform(postAs(USER, "/notifications/5/read"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/notifications"));

        verify(notificationService).markRead(USER, 5, IP);
    }

    @Test
    void aUserIdInTheRequestIsNeverUsed() throws Exception {
        mvc.perform(postAs(USER, "/notifications/5/read").param("userId", "20").param("user_id", "20"))
                .andExpect(redirectedUrl("/notifications"));

        // The owner is always the session user.
        verify(notificationService).markRead(USER, 5, IP);
        verify(notificationService, never()).markRead(eq(TECH), anyLong(), any());
    }

    @Test
    void somebodyElsesNotificationIsThe404Page() throws Exception {
        doThrow(new NotFoundException("Notification not found")).when(notificationService).markRead(TECH, 5, IP);

        mvc.perform(postAs(TECH, "/notifications/5/read")).andExpect(status().isNotFound());
    }

    @Test
    void anIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(postAs(USER, "/notifications/abc/read")).andExpect(status().isBadRequest());

        verify(notificationService, never()).markRead(any(), anyLong(), any());
    }

    // ---- mark all as read ----

    @Test
    void markAllGoesToTheServiceForTheSessionUserAndSaysSo() throws Exception {
        when(notificationService.markAllRead(ADMIN, IP)).thenReturn(4);

        mvc.perform(postAs(ADMIN, "/notifications/read-all"))
                .andExpect(redirectedUrl("/notifications"))
                .andExpect(flash().attribute("success", "All notifications marked as read."));

        verify(notificationService).markAllRead(ADMIN, IP);
        // "read-all" is its own route and is never taken for a notification id.
        verify(notificationService, never()).markRead(any(), anyLong(), any());
    }

    // ---- CSRF and methods ----

    @ParameterizedTest
    @ValueSource(strings = {"/notifications/5/read", "/notifications/read-all"})
    void aPostWithoutTheCsrfTokenIsRefusedBeforeTheServiceIsReached(String path) throws Exception {
        mvc.perform(post(path).session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(post(path).session(session(USER)).param("_csrf", "wrong-token"))
                .andExpect(status().isForbidden());

        verify(auditService, times(2)).log(eq(USER.id()), eq("CSRF_REJECTED"), any(), any(), any(), anyString());
        verify(notificationService, never()).markRead(any(), anyLong(), any());
        verify(notificationService, never()).markAllRead(any(), any());
    }

    @Test
    void nothingIsMarkedByAGet() throws Exception {
        mvc.perform(get("/notifications/5/read").session(session(USER))).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/notifications/read-all").session(session(USER)))
                .andExpect(status().isMethodNotAllowed());

        verify(notificationService, never()).markRead(any(), anyLong(), any());
        verify(notificationService, never()).markAllRead(any(), any());
    }
}
