package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;

/**
 * Puts the bell count and the alert count into the model of every page that is
 * about to be rendered for a logged-in person, under the name {@link #ATTRIBUTE}.
 * The layout shows nothing when the attribute is missing, so this class may
 * always do nothing: when there is no page to render, nobody logged in, no
 * NotificationService, or an error while counting. A broken badge never breaks
 * a page. Built by CommentWebConfig; not a bean of its own.
 */
public class LayoutBadgeInterceptor implements HandlerInterceptor {

    /** The model attribute templates/layout/base.html looks for. */
    public static final String ATTRIBUTE = "layoutBadge";

    private static final Logger log = LoggerFactory.getLogger(LayoutBadgeInterceptor.class);

    private final ObjectProvider<NotificationService> notificationService;

    public LayoutBadgeInterceptor(ObjectProvider<NotificationService> notificationService) {
        this.notificationService = notificationService;
    }

    @Override
    public void postHandle(HttpServletRequest request, HttpServletResponse response, Object handler,
                           ModelAndView modelAndView) {
        if (modelAndView == null || isRedirectOrForward(modelAndView.getViewName())) {
            // Nothing is rendered here: the page that follows a redirect gets its own count.
            return;
        }
        HttpSession session = request.getSession(false);
        Object attr = session == null ? null : session.getAttribute(SessionUser.ATTR);
        if (!(attr instanceof SessionUser me)) {
            return;
        }
        try {
            NotificationService service = notificationService.getIfAvailable();
            if (service == null) {
                return;
            }
            modelAndView.addObject(ATTRIBUTE, service.badge(me));
        } catch (RuntimeException e) {
            // The class only: an exception message could carry SQL or data.
            log.warn("The notification badge could not be counted for user {} ({})", me.id(),
                    e.getClass().getSimpleName());
        }
    }

    private static boolean isRedirectOrForward(String viewName) {
        return viewName != null && (viewName.startsWith("redirect:") || viewName.startsWith("forward:"));
    }
}
