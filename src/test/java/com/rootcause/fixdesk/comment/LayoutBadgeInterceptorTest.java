package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** The interceptor behind the bell and the banner: it adds the badge, or it does nothing at all. */
class LayoutBadgeInterceptorTest {

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final NotificationService service = mock(NotificationService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<NotificationService> provider = mock(ObjectProvider.class);
    private final LayoutBadgeInterceptor interceptor = new LayoutBadgeInterceptor(provider);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    private void theServiceIsPresent() {
        when(provider.getIfAvailable()).thenReturn(service);
    }

    private static MockHttpServletRequest requestAs(SessionUser user) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/tickets/mine");
        if (user != null) {
            request.getSession(true).setAttribute(SessionUser.ATTR, user);
        }
        return request;
    }

    private ModelAndView after(SessionUser user, String viewName) {
        ModelAndView page = new ModelAndView(viewName);
        interceptor.postHandle(requestAs(user), response, new Object(), page);
        return page;
    }

    // ---- the badge is added ----

    @Test
    void aUsersPageGetsTheBadgeTheServiceCountedForThatUser() {
        theServiceIsPresent();
        when(service.badge(USER)).thenReturn(new LayoutBadge(3, 0));

        ModelAndView page = after(USER, "ticket/mine");

        assertThat(page.getModel()).containsEntry("layoutBadge", new LayoutBadge(3, 0));
        verify(service).badge(USER);
    }

    @Test
    void aStaffPageGetsTheBadgeWithTheAlertCount() {
        theServiceIsPresent();
        when(service.badge(TECH)).thenReturn(new LayoutBadge(2, 1));
        when(service.badge(ADMIN)).thenReturn(new LayoutBadge(0, 4));

        assertThat(after(TECH, "triage/queue").getModel()).containsEntry("layoutBadge", new LayoutBadge(2, 1));
        assertThat(after(ADMIN, "triage/queue").getModel()).containsEntry("layoutBadge", new LayoutBadge(0, 4));
    }

    @Test
    void whatThePageAlreadyHasInItsModelStaysThere() {
        theServiceIsPresent();
        when(service.badge(USER)).thenReturn(new LayoutBadge(1, 0));
        ModelAndView page = new ModelAndView("ticket/mine");
        page.addObject("tickets", "the list");

        interceptor.postHandle(requestAs(USER), response, new Object(), page);

        assertThat(page.getModel()).containsEntry("tickets", "the list").containsKey("layoutBadge");
        assertThat(page.getViewName()).isEqualTo("ticket/mine");
    }

    @Test
    void aServiceThatAnswersNothingLeavesNoBadgeToShow() {
        // A mocked service in a controller test answers null: the layout treats that as no badge.
        theServiceIsPresent();

        ModelAndView page = after(USER, "ticket/mine");

        assertThat(page.getModel().get("layoutBadge")).isNull();
    }

    // ---- nothing happens ----

    @Test
    void aRequestThatRendersNoPageIsLeftAlone() {
        theServiceIsPresent();

        assertThatCode(() -> interceptor.postHandle(requestAs(USER), response, new Object(), null))
                .doesNotThrowAnyException();

        verifyNoInteractions(provider);
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"redirect:/tickets/7", "redirect:/notifications", "forward:/error"})
    void aRedirectOrAForwardGetsNoBadgeAndCostsNoQuery(String viewName) {
        theServiceIsPresent();

        ModelAndView page = after(USER, viewName);

        assertThat(page.getModel()).doesNotContainKey("layoutBadge");
        verifyNoInteractions(provider);
        verifyNoInteractions(service);
    }

    @Test
    void withoutASessionOrWithoutAUserInItThereIsNoBadge() {
        theServiceIsPresent();
        MockHttpServletRequest withEmptySession = new MockHttpServletRequest("GET", "/login");
        withEmptySession.getSession(true);
        ModelAndView first = new ModelAndView("auth/login");
        ModelAndView second = new ModelAndView("auth/login");

        interceptor.postHandle(requestAs(null), response, new Object(), first);
        interceptor.postHandle(withEmptySession, response, new Object(), second);

        assertThat(first.getModel()).doesNotContainKey("layoutBadge");
        assertThat(second.getModel()).doesNotContainKey("layoutBadge");
        verifyNoInteractions(service);
    }

    @Test
    void lookingForTheUserNeverCreatesASession() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login");

        interceptor.postHandle(request, response, new Object(), new ModelAndView("auth/login"));

        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void somethingElseUnderTheUsersSessionNameIsNotAUser() {
        theServiceIsPresent();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/tickets/mine");
        request.getSession(true).setAttribute(SessionUser.ATTR, "not a user");
        ModelAndView page = new ModelAndView("ticket/mine");

        interceptor.postHandle(request, response, new Object(), page);

        assertThat(page.getModel()).doesNotContainKey("layoutBadge");
        verifyNoInteractions(service);
    }

    @Test
    void withoutTheServiceBeanThePageIsLeftAsItIs() {
        // Every web slice that does not hold the Module 5 beans.
        when(provider.getIfAvailable()).thenReturn(null);

        ModelAndView page = after(TECH, "triage/queue");

        assertThat(page.getModel()).doesNotContainKey("layoutBadge");
        assertThat(page.getViewName()).isEqualTo("triage/queue");
    }

    @Test
    void aServiceThatThrowsNeverBreaksThePage() {
        theServiceIsPresent();
        when(service.badge(any())).thenThrow(new IllegalStateException("database is away"));

        ModelAndView page = new ModelAndView("triage/queue");
        assertThatCode(() -> interceptor.postHandle(requestAs(TECH), response, new Object(), page))
                .doesNotThrowAnyException();

        assertThat(page.getModel()).doesNotContainKey("layoutBadge");
        assertThat(page.getViewName()).isEqualTo("triage/queue");
    }

    @Test
    void aProviderThatThrowsNeverBreaksThePageEither() {
        when(provider.getIfAvailable()).thenThrow(new NoSuchBeanDefinitionException(NotificationService.class));

        ModelAndView page = new ModelAndView("triage/queue");
        assertThatCode(() -> interceptor.postHandle(requestAs(TECH), response, new Object(), page))
                .doesNotThrowAnyException();

        assertThat(page.getModel()).doesNotContainKey("layoutBadge");
    }

    // ---- how it is wired ----

    @Test
    void theInterceptorIsNoBeanOfItsOwnAndTheConfigurerTakesTheServiceThroughAProvider() throws Exception {
        // As a bean it would need the service in every web slice.
        assertThat(LayoutBadgeInterceptor.class.isAnnotationPresent(Component.class)).isFalse();
        assertThat(CommentWebConfig.class.isAnnotationPresent(Configuration.class)).isTrue();
        assertThat(WebMvcConfigurer.class).isAssignableFrom(CommentWebConfig.class);
        assertThat(CommentWebConfig.class.getConstructor(ObjectProvider.class)).isNotNull();
    }

    @Test
    void itRunsAfterTheAuthorizationChainAndNeverForStaticFilesLoginErrorOrTheApi() {
        // config/WebConfig uses the orders 0 to 3.
        assertThat(CommentWebConfig.ORDER).isEqualTo(10);
        assertThat(CommentWebConfig.EXCLUDED).containsExactlyInAnyOrder("/css/**", "/js/**", "/vendor/**",
                "/sw.js", "/favicon.ico", "/login", "/register", "/error", "/api/**");
    }
}
