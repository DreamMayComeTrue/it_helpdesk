package com.rootcause.fixdesk.comment;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.report.ReportController;
import com.rootcause.fixdesk.report.ReportFixtures;
import com.rootcause.fixdesk.report.ReportService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketController;
import com.rootcause.fixdesk.ticket.TicketService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Pages of other modules in a web slice that holds no Module 5 service, as every
 * controller test written before Module 5 is: the interceptor is registered, finds
 * no NotificationService, and the layout renders the bell and the banner slot
 * exactly as it did before.
 */
@WebMvcTest(controllers = {ReportController.class, TicketController.class})
class LayoutWithoutBadgeTest {

    private static final String BELL_AS_BEFORE =
            "Notifications <span id=\"notification-count\" class=\"badge text-bg-danger d-none\">0</span>";
    private static final String BANNER_AS_BEFORE = "<div id=\"urgent-banner\"></div>";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ApplicationContext context;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private ReportService reportService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
        ReportFixtures.stubEmpty(reportService);
    }

    private String page(SessionUser who, String path, String viewName) throws Exception {
        return mvc.perform(get(path).session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name(viewName))
                .andExpect(model().attributeDoesNotExist("layoutBadge"))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void theSliceHoldsTheConfigurerButNoNotificationService() {
        assertThat(context.getBeansOfType(CommentWebConfig.class)).hasSize(1);
        assertThat(context.getBeansOfType(NotificationService.class)).isEmpty();
        assertThat(context.getBeansOfType(LayoutBadgeInterceptor.class)).isEmpty();
    }

    @Test
    void aStaffPageRendersWithTheBellHiddenAndTheBannerSlotEmpty() throws Exception {
        for (SessionUser who : List.of(TECH, ADMIN)) {
            // A technician gets their own performance page, an admin the dashboard.
            String html = page(who, "/reports", who.isAdmin() ? "report/dashboard" : "report/performance");

            assertThat(html).as(who.name()).contains(BELL_AS_BEFORE).contains(BANNER_AS_BEFORE)
                    .doesNotContain("urgent alert").doesNotContain("alert-danger");
        }
    }

    @Test
    void aUsersPageRendersWithTheBellHiddenAndTheBannerSlotEmpty() throws Exception {
        when(ticketService.listMine(USER, null)).thenReturn(List.of());

        String html = page(USER, "/tickets/mine", "ticket/mine");

        assertThat(html).contains(BELL_AS_BEFORE).contains(BANNER_AS_BEFORE).contains("My Tickets")
                .doesNotContain("urgent alert").doesNotContain("/alerts");
    }

    @Test
    void nobodyLoggedInIsStillSentToLoginByTheAuthorizationChain() throws Exception {
        // The new interceptor runs after the chain and changes nothing about it.
        mvc.perform(get("/reports")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/reports").session(session(USER))).andExpect(status().isForbidden());
    }
}
