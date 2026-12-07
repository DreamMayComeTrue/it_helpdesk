package com.rootcause.fixdesk.config;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.Set;

import jakarta.servlet.ServletContext;
import jakarta.servlet.SessionTrackingMode;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.ServletContextInitializer;

class SessionTrackingConfigTest {

    @Test
    void theSessionIdIsAcceptedFromTheCookieOnlyNeverFromTheUrl() throws Exception {
        ServletContext servletContext = mock(ServletContext.class);
        ServletContextInitializer initializer = new SessionTrackingConfig().cookieOnlySessionTracking();

        initializer.onStartup(servletContext);

        verify(servletContext).setSessionTrackingModes(Set.of(SessionTrackingMode.COOKIE));
        verifyNoMoreInteractions(servletContext);
    }
}
