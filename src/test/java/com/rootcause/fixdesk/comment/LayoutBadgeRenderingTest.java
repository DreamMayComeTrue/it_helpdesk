package com.rootcause.fixdesk.comment;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The bell and the urgent banner as the real layout renders them: the real
 * LayoutBadgeInterceptor from CommentWebConfig and templates/layout/base.html,
 * with a mocked NotificationService that decides the counts.
 */
@WebMvcTest(controllers = NotificationController.class)
class LayoutBadgeRenderingTest {

    /** The bell exactly as the layout wrote it before Module 5. */
    private static final String BELL_HIDDEN =
            "Notifications <span id=\"notification-count\" class=\"badge text-bg-danger d-none\">0</span>";
    private static final String BANNER_EMPTY = "<div id=\"urgent-banner\"></div>";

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
        when(notificationService.listMine(any())).thenReturn(List.of());
    }

    private void badgeFor(SessionUser who, long unread, long openAlerts) {
        when(notificationService.badge(who)).thenReturn(new LayoutBadge(unread, openAlerts));
    }

    private String page(SessionUser who) throws Exception {
        return mvc.perform(get("/notifications").session(session(who)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static String banner(String html) {
        int from = html.indexOf("<div id=\"urgent-banner\">");
        assertThat(from).as("the page has the banner slot").isGreaterThanOrEqualTo(0);
        return html.substring(from, html.indexOf("<div class=\"container-fluid\">", from));
    }

    // ---- the bell ----

    @ParameterizedTest
    @CsvSource({"1, 1", "3, 3", "99, 99", "100, 99+", "2500, 99+"})
    void theBellShowsTheUnreadCountAnd99PlusAbove99(long unread, String shown) throws Exception {
        badgeFor(USER, unread, 0);

        String html = page(USER);

        assertThat(html).contains("<span id=\"notification-count\" class=\"badge text-bg-danger\">" + shown
                + "</span>");
        assertThat(html).doesNotContain("d-none");
    }

    @Test
    void theBellIsHiddenAtZero() throws Exception {
        badgeFor(USER, 0, 0);

        assertThat(page(USER)).contains(BELL_HIDDEN);
    }

    @Test
    void theBellStillLinksToTheNotificationsOfEveryRole() throws Exception {
        badgeFor(USER, 2, 0);
        badgeFor(TECH, 4, 0);
        badgeFor(ADMIN, 6, 0);

        assertThat(page(USER)).contains("href=\"/notifications\" aria-label=\"Notifications\"").contains(">2</span>");
        assertThat(page(TECH)).contains(">4</span>");
        assertThat(page(ADMIN)).contains(">6</span>");
    }

    // ---- the banner ----

    @Test
    void aTechnicianSeesTheBannerWithTheNumberOfWaitingAlertsAndALinkToThem() throws Exception {
        badgeFor(TECH, 0, 2);

        String banner = banner(page(TECH));

        assertThat(banner).contains("<div class=\"alert alert-danger rounded-0 mb-0\" role=\"alert\">")
                .contains("<span>2 urgent alerts are waiting for acknowledgement.</span>")
                .contains("<a class=\"alert-link\" href=\"/alerts\">Open alerts</a>");
    }

    @Test
    void anAdminSeesTheBannerTooAndOneAlertReadsAsOne() throws Exception {
        badgeFor(ADMIN, 5, 1);

        String html = page(ADMIN);

        assertThat(banner(html)).contains("<span>1 urgent alert is waiting for acknowledgement.</span>")
                .contains("href=\"/alerts\"");
        assertThat(html).contains("<span id=\"notification-count\" class=\"badge text-bg-danger\">5</span>");
    }

    @Test
    void staffSeeNoBannerWhenNoAlertWaits() throws Exception {
        badgeFor(TECH, 3, 0);
        badgeFor(ADMIN, 0, 0);

        assertThat(page(TECH)).contains(BANNER_EMPTY).doesNotContain("urgent alert");
        assertThat(page(ADMIN)).contains(BANNER_EMPTY).doesNotContain("urgent alert");
    }

    @Test
    void aUserNeverSeesTheBannerWhateverTheCountSays() throws Exception {
        // The service never counts alerts for a user; the layout does not rely on that.
        badgeFor(USER, 1, 7);

        String html = page(USER);

        assertThat(html).contains(BANNER_EMPTY).doesNotContain("urgent alert").doesNotContain("href=\"/alerts\"");
    }

    // ---- no badge ----

    @Test
    void aServiceThatAnswersNothingLeavesTheLayoutAsItWasBeforeModule5() throws Exception {
        // The mocked service answers null for the badge.
        String html = page(TECH);

        assertThat(html).contains(BELL_HIDDEN).contains(BANNER_EMPTY).doesNotContain("urgent alert");
    }

    @Test
    void aServiceThatThrowsStillGivesThePageWithoutBadgeAndBanner() throws Exception {
        when(notificationService.badge(any())).thenThrow(new IllegalStateException("database is away"));

        mvc.perform(get("/notifications").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(model().attributeDoesNotExist("layoutBadge"));

        assertThat(page(ADMIN)).contains(BELL_HIDDEN).contains(BANNER_EMPTY)
                .contains("You have no notifications.");
    }

    // ---- one count per page, none for a redirect ----

    @Test
    void aPageCostsOneCountAndARedirectCostsNone() throws Exception {
        badgeFor(USER, 1, 0);

        page(USER);
        verify(notificationService, times(1)).badge(USER);

        mvc.perform(post("/notifications/read-all").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/notifications"));
        mvc.perform(post("/notifications/5/read").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/notifications"));
        // Still the one call of the page above.
        verify(notificationService, times(1)).badge(USER);
    }

    @Test
    void aRequestThatIsRefusedBeforeItsHandlerCostsNoCount() throws Exception {
        mvc.perform(post("/notifications/read-all").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(get("/notifications")).andExpect(redirectedUrl("/login"));

        verify(notificationService, never()).badge(any());
    }

    // ---- the menu ----

    @Test
    void staffHaveAnAlertsLinkInTheMenuAndUsersDoNot() throws Exception {
        String link = "<li class=\"nav-item\"><a class=\"nav-link\" href=\"/alerts\">Alerts</a></li>";

        assertThat(page(TECH)).contains(link);
        assertThat(page(ADMIN)).contains(link);
        assertThat(page(USER)).doesNotContain("/alerts").doesNotContain(">Alerts<");
    }
}
