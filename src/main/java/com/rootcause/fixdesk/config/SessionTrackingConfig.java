package com.rootcause.fixdesk.config;

import java.util.Set;

import jakarta.servlet.SessionTrackingMode;

import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The session id travels in the cookie only. Set here in code and not in
 * application.properties, so it holds on every machine whatever its local file says.
 */
@Configuration
public class SessionTrackingConfig {

    /**
     * Without this the server also accepts ";jsessionid=..." in the URL, and links
     * and form actions can carry it into the browser history, a Referer header or a log.
     */
    @Bean
    public ServletContextInitializer cookieOnlySessionTracking() {
        return servletContext -> servletContext.setSessionTrackingModes(Set.of(SessionTrackingMode.COOKIE));
    }
}
