package com.rootcause.fixdesk.security;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import java.util.Arrays;

import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.user.UserService;

import org.springframework.mock.web.MockHttpSession;

/**
 * Sessions for controller tests. The interceptors are real in a @WebMvcTest, so a
 * request needs a session with a user and a CSRF token, and the mocked UserService
 * must agree that the user still exists with the same role.
 */
public final class TestSessions {

    /** Send it as the {@code _csrf} parameter of every POST that should pass CsrfInterceptor. */
    public static final String TOKEN = "test-csrf-token";

    public static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    public static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    public static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private TestSessions() {
    }

    /** A session that holds the CSRF token and, unless {@code user} is null, a logged-in user. */
    public static MockHttpSession session(SessionUser user) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(CsrfTokens.ATTR, TOKEN);
        if (user != null) {
            session.setAttribute(SessionUser.ATTR, user);
        }
        return session;
    }

    /**
     * Makes AuthInterceptor accept the given users: the mocked service returns each one
     * unchanged for its id, and nobody for any other id.
     */
    public static void stubActive(UserService userService, SessionUser... users) {
        when(userService.currentSessionUser(anyLong())).thenAnswer(invocation -> {
            long id = invocation.getArgument(0);
            return Arrays.stream(users).filter(user -> user.id() == id).findFirst();
        });
    }
}
