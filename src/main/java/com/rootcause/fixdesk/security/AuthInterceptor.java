package com.rootcause.fixdesk.security;

import java.util.Optional;

import com.rootcause.fixdesk.user.UserService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * First link of the authorization chain: is there a valid session?
 * No session: redirect to the login page. Account deactivated since login, or its
 * role changed: the session is ended on its next request, so old rights never
 * outlive the change. A changed name only refreshes the copy in the session.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final UserService userService;

    public AuthInterceptor(UserService userService) {
        this.userService = userService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        HttpSession session = request.getSession(false);
        Object attr = session == null ? null : session.getAttribute(SessionUser.ATTR);
        if (!(attr instanceof SessionUser user)) {
            response.sendRedirect(request.getContextPath() + "/login");
            return false;
        }
        Optional<SessionUser> current = userService.currentSessionUser(user.id());
        if (current.isEmpty() || current.get().role() != user.role()) {
            // Deactivated, deleted, promoted or demoted: log in again to get the right menu and rights.
            session.invalidate();
            response.sendRedirect(request.getContextPath() + "/login");
            return false;
        }
        if (!current.get().equals(user)) {
            // Only the name differs (an admin edited it).
            session.setAttribute(SessionUser.ATTR, current.get());
        }
        return true;
    }
}
