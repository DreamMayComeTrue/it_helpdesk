package com.rootcause.fixdesk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

class AuthInterceptorTest {

    private final UserService userService = mock(UserService.class);
    private final AuthInterceptor interceptor = new AuthInterceptor(userService);

    private static MockHttpServletRequest requestAs(SessionUser user, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.getSession(true).setAttribute(SessionUser.ATTR, user);
        return request;
    }

    private static MockHttpSession sessionOf(MockHttpServletRequest request) {
        return (MockHttpSession) request.getSession(false);
    }

    @Test
    void noSessionRedirectsToLoginWithoutAskingTheDatabase() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/tickets/mine");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getRedirectedUrl()).isEqualTo("/login");
        verifyNoInteractions(userService);
    }

    @Test
    void unchangedAccountPassesAndKeepsItsSession() throws Exception {
        SessionUser user = new SessionUser(10, "Aina", Role.USER);
        when(userService.currentSessionUser(10)).thenReturn(Optional.of(new SessionUser(10, "Aina", Role.USER)));
        MockHttpServletRequest request = requestAs(user, "/tickets/mine");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        assertThat(sessionOf(request).isInvalid()).isFalse();
        assertThat(sessionOf(request).getAttribute(SessionUser.ATTR)).isEqualTo(user);
    }

    @Test
    void deactivatedAccountLosesItsSession() throws Exception {
        when(userService.currentSessionUser(10)).thenReturn(Optional.empty());
        MockHttpServletRequest request = requestAs(new SessionUser(10, "Aina", Role.USER), "/tickets/mine");
        MockHttpSession session = sessionOf(request);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getRedirectedUrl()).isEqualTo("/login");
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void demotedAdminLosesTheSessionAndTheNextRequestIsNotLetThrough() throws Exception {
        when(userService.currentSessionUser(1)).thenReturn(Optional.of(new SessionUser(1, "Admin", Role.TECHNICIAN)));
        MockHttpServletRequest request = requestAs(new SessionUser(1, "Admin", Role.ADMIN), "/admin/users");
        MockHttpSession session = sessionOf(request);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getRedirectedUrl()).isEqualTo("/login");
        assertThat(session.isInvalid()).isTrue();

        // The browser comes back without a usable session: still no way in.
        MockHttpServletRequest next = new MockHttpServletRequest("GET", "/admin/users");
        MockHttpServletResponse nextResponse = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(next, nextResponse, new Object())).isFalse();
        assertThat(nextResponse.getRedirectedUrl()).isEqualTo("/login");
    }

    @Test
    void promotedUserMustLogInAgainToo() throws Exception {
        when(userService.currentSessionUser(10)).thenReturn(Optional.of(new SessionUser(10, "Aina", Role.TECHNICIAN)));
        MockHttpServletRequest request = requestAs(new SessionUser(10, "Aina", Role.USER), "/tickets/mine");
        MockHttpSession session = sessionOf(request);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isFalse();
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void changedNameIsRefreshedInTheSessionAndTheRequestContinues() throws Exception {
        SessionUser fresh = new SessionUser(10, "Aina Binti Ali", Role.USER);
        when(userService.currentSessionUser(10)).thenReturn(Optional.of(fresh));
        MockHttpServletRequest request = requestAs(new SessionUser(10, "Aina", Role.USER), "/tickets/mine");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
        assertThat(response.getRedirectedUrl()).isNull();
        assertThat(sessionOf(request).isInvalid()).isFalse();
        assertThat(sessionOf(request).getAttribute(SessionUser.ATTR)).isEqualTo(fresh);
    }
}
