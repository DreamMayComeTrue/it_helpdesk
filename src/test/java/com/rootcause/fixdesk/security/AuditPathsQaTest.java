package com.rootcause.fixdesk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

/** QA: more shapes of path parameters, and the two interceptors with them. */
class AuditPathsQaTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/a;b;c/d;e                       | /a/d",
            "/a;;;/b;                         | /a/b",
            "//                               | //",
            "/a/b/;                           | /a/b/",
            "a;x/b                            | a/b",
            "/tickets/5%3Bjsessionid=ABC/edit | /tickets/5%3Bjsessionid=ABC/edit",
            "/k%3bx;jsessionid=Z              | /k%3bx",
            "/caf%C3%A9;v=1/menu              | /caf%C3%A9/menu",
            "/a=b/c;d=e/f                     | /a=b/c/f",
    })
    void moreShapes(String requested, String logged) {
        assertThat(AuditPaths.withoutParameters(requested)).isEqualTo(logged);
    }

    @Test
    void anEncodedSemicolonIsLeftAsItIsBecauseItIsNotAPathParameter() {
        String path = "/tickets/5%3Bjsessionid=ABC";

        assertThat(AuditPaths.withoutParameters(path)).isSameAs(path);
    }

    @Test
    void aVeryLongPathWithManyParametersIsHandled() {
        String path = "/x;jsessionid=ABC".repeat(10_000);

        assertThat(AuditPaths.withoutParameters(path)).isEqualTo("/x".repeat(10_000));
    }

    @Test
    void roleGuardStillDeniesAndLogsTheCleanPathWhenEverySegmentCarriesParameters() throws Exception {
        AuditService audit = mock(AuditService.class);
        RoleGuard guard = new RoleGuard(audit);
        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/tickets;a=1/7;jsessionid=SECRET/cancel;b=2");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionUser.ATTR, new SessionUser(1, "Admin", Role.ADMIN));
        request.setSession(session);

        assertThat(guard.preHandle(request, new MockHttpServletResponse(), new Object())).isFalse();

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(1L), eq("ACCESS_DENIED"), any(), any(), detail.capture(), any());
        assertThat(detail.getValue()).isEqualTo("POST /tickets/7/cancel");
    }
}
