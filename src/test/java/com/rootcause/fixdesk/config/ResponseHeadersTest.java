package com.rootcause.fixdesk.config;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.VoicePinPolicy;
import com.rootcause.fixdesk.ticket.TicketController;
import com.rootcause.fixdesk.ticket.TicketService;
import com.rootcause.fixdesk.user.AuthController;
import com.rootcause.fixdesk.user.ProfileController;
import com.rootcause.fixdesk.user.ProfileService;
import com.rootcause.fixdesk.user.ProfileView;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The headers every page carries, through MockMvc with the real interceptor chain. */
@WebMvcTest(controllers = {TicketController.class, ProfileController.class, AuthController.class})
class ResponseHeadersTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private ProfileService profileService;
    @MockitoBean
    private PasswordService passwordService;
    @MockitoBean
    private VoicePinPolicy voicePinPolicy;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
        when(passwordService.validate(anyString())).thenReturn(Optional.empty());
        when(voicePinPolicy.lengthRule()).thenReturn("6 to 8 digits");
        when(ticketService.listMine(USER, null)).thenReturn(List.of());
        when(profileService.view(USER)).thenReturn(new ProfileView(USER.id(), USER.name(), "aina@utm.my",
                USER.role(), "OFF_DUTY", false, LocalDateTime.of(2026, 12, 1, 9, 0)));
    }

    private static void carriesTheThreeHeaders(ResultActions result) throws Exception {
        result.andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));
    }

    @Test
    void myTicketsIsNeverStoredByTheBrowser() throws Exception {
        carriesTheThreeHeaders(mvc.perform(get("/tickets/mine").session(session(USER)))
                .andExpect(status().isOk()));
    }

    @Test
    void theProfilePageIsNeverStoredByTheBrowser() throws Exception {
        carriesTheThreeHeaders(mvc.perform(get("/profile").session(session(USER)))
                .andExpect(status().isOk()));
    }

    @Test
    void loginAndRegisterCarryTheHeadersWithoutASession() throws Exception {
        carriesTheThreeHeaders(mvc.perform(get("/login")).andExpect(status().isOk()));
        carriesTheThreeHeaders(mvc.perform(get("/register")).andExpect(status().isOk()));
    }

    @Test
    void aRedirectToLoginAndARefusalCarryTheHeadersToo() throws Exception {
        carriesTheThreeHeaders(mvc.perform(get("/tickets/mine")).andExpect(redirectedUrl("/login")));
        carriesTheThreeHeaders(mvc.perform(get("/tickets/mine").session(session(TECH)))
                .andExpect(status().isForbidden()));
        // No CSRF token: refused by the last link of the chain.
        carriesTheThreeHeaders(mvc.perform(post("/profile/password").session(session(USER)))
                .andExpect(status().isForbidden()));
    }

    @Test
    void staticFilesMayStillBeCached() throws Exception {
        for (String path : List.of("/css/fixdesk.css", "/js/ticket-form.js")) {
            MockHttpServletResponse response = mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andReturn().getResponse();

            assertThat(response.getHeaders("Cache-Control")).as(path).noneMatch(value -> value.contains("no-store"));
        }
    }
}
