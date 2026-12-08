package com.rootcause.fixdesk.comment;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers Module 5's interceptor for the bell and the alert banner. It runs
 * after the authorization chain of config/WebConfig (orders 0 to 3), and only
 * for pages: never for static files, the pages without a session, the error
 * page or the API. The NotificationService is taken through an ObjectProvider,
 * so the web layer also starts where that service is not present.
 */
@Configuration
public class CommentWebConfig implements WebMvcConfigurer {

    /** After AuthInterceptor, RoleGuard and CsrfInterceptor. */
    static final int ORDER = 10;

    static final String[] EXCLUDED = {"/css/**", "/js/**", "/vendor/**", "/sw.js", "/favicon.ico",
            "/login", "/register", "/error", "/api/**"};

    private final ObjectProvider<NotificationService> notificationService;

    public CommentWebConfig(ObjectProvider<NotificationService> notificationService) {
        this.notificationService = notificationService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new LayoutBadgeInterceptor(notificationService)).order(ORDER)
                .excludePathPatterns(EXCLUDED);
    }
}
