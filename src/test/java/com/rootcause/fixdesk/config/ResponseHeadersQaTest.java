package com.rootcause.fixdesk.config;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.ticket.Category;
import com.rootcause.fixdesk.ticket.Location;
import com.rootcause.fixdesk.ticket.TicketController;
import com.rootcause.fixdesk.ticket.TicketFormOptions;
import com.rootcause.fixdesk.ticket.TicketService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** QA: the three headers on POST results, service-level 403 and 404, unmapped pages; none of no-store on static files. */
@WebMvcTest(controllers = TicketController.class)
class ResponseHeadersQaTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        stubActive(userService, USER, TECH, ADMIN);
        when(ticketService.newFormOptions()).thenReturn(new TicketFormOptions(
                List.of(new Category(2, "Projector / AV")),
                List.of(new Location(4, "Lecture Room 1", "Block A", false, null, false)), "07-555 0100"));
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static void carriesExactlyOneOfEachHeader(MockHttpServletResponse response) {
        assertThat(response.getHeaders("Cache-Control")).containsExactly("no-store");
        assertThat(response.getHeaders("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(response.getHeaders("X-Frame-Options")).containsExactly("DENY");
    }

    @Test
    void aSuccessfulPostAndItsRedirectCarryTheHeaders() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);

        MockHttpServletResponse response = mvc.perform(post("/tickets/new").session(session(USER))
                        .param("_csrf", TOKEN).param("title", "Projector will not turn on")
                        .param("description", "No light at all from the ceiling projector.")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(redirectedUrl("/tickets/5"))
                .andReturn().getResponse();

        carriesExactlyOneOfEachHeader(response);
    }

    @Test
    void aFormThatComesBackWithErrorsAfterAPostCarriesTheHeaders() throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/tickets/new").session(session(USER))
                        .param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andReturn().getResponse();

        carriesExactlyOneOfEachHeader(response);
    }

    @Test
    void aServiceLevel403And404CarryTheHeaders() throws Exception {
        when(ticketService.get(eq(USER), eq(1L), any())).thenThrow(new ForbiddenException("no"));
        when(ticketService.get(eq(USER), eq(99999L), any())).thenThrow(new NotFoundException("no"));

        MockHttpServletResponse forbidden = perform(get("/tickets/1").session(session(USER)));
        MockHttpServletResponse missing = perform(get("/tickets/99999").session(session(USER)));

        assertThat(forbidden.getStatus()).isEqualTo(403);
        carriesExactlyOneOfEachHeader(forbidden);
        assertThat(missing.getStatus()).isEqualTo(404);
        carriesExactlyOneOfEachHeader(missing);
    }

    @Test
    void aPageThatDoesNotExistCarriesTheHeaders() throws Exception {
        MockHttpServletResponse response = perform(get("/no-such-page").session(session(USER)));

        assertThat(response.getStatus()).isEqualTo(404);
        carriesExactlyOneOfEachHeader(response);
    }

    @Test
    void aRoleGuardRefusalOfAPostCarriesTheHeaders() throws Exception {
        MockHttpServletResponse response = perform(post("/tickets/7/cancel").session(session(ADMIN))
                .param("_csrf", TOKEN));

        assertThat(response.getStatus()).isEqualTo(403);
        carriesExactlyOneOfEachHeader(response);
    }

    @Test
    void aBadlyFormedIdCarriesTheHeaders() throws Exception {
        MockHttpServletResponse response = perform(get("/tickets/abc").session(session(USER)));

        assertThat(response.getStatus()).isEqualTo(400);
        carriesExactlyOneOfEachHeader(response);
    }

    @Test
    void noStaticPathGetsNoStoreWhetherTheFileExistsOrNot() throws Exception {
        for (String path : List.of("/vendor/bootstrap/css/bootstrap.min.css", "/vendor/bootstrap/js/bootstrap.bundle.min.js",
                "/sw.js", "/favicon.ico", "/css/missing.css")) {
            MockHttpServletResponse response = perform(get(path));

            assertThat(response.getHeaders("Cache-Control")).as(path).noneMatch(value -> value.contains("no-store"));
            assertThat(response.getStatus()).as(path).isNotEqualTo(302);
        }
    }

    @Test
    void aStaticLookingPathWithAPathParameterIsStillTreatedAsStatic() throws Exception {
        MockHttpServletResponse response = perform(get("/css/fixdesk.css;jsessionid=ABC"));

        assertThat(response.getStatus()).isNotEqualTo(302);
        assertThat(response.getHeaders("Cache-Control")).noneMatch(value -> value.contains("no-store"));
    }

    @Test
    void theEditPageForAnotherUsersTicketCarriesTheHeadersOnIts403() throws Exception {
        when(ticketService.editFormOptions(eq(USER), anyLong(), any())).thenThrow(new ForbiddenException("no"));

        MockHttpServletResponse response = perform(post("/tickets/1/edit").session(session(USER))
                .param("_csrf", TOKEN).param("title", "Anything at all"));

        assertThat(response.getStatus()).isEqualTo(403);
        carriesExactlyOneOfEachHeader(response);
    }
}
