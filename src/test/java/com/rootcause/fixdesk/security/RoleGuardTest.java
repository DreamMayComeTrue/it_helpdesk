package com.rootcause.fixdesk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.server.PathContainer;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RoleGuardTest {

    private final AuditService audit = mock(AuditService.class);
    private final RoleGuard guard = new RoleGuard(audit);

    @ParameterizedTest
    @CsvSource({
            // path,                 USER,  TECHNICIAN, ADMIN
            "/admin/users,           false, false, true",
            "/admin/locations/3,     false, false, true",
            "/audit,                 false, false, true",
            "/audit/search,          false, false, true",
            "/triage/queue,          false, true,  true",
            "/triage/7/override,     false, false, true",
            "/triage/7/assign,       false, false, true",
            "/ai-actions,            false, true,  true",
            "/incidents/2,           false, true,  true",
            "/duty,                  false, true,  true",
            "/alerts/4/ack,          false, true,  true",
            "/call/9,                false, true,  true",
            "/kb/manage,             false, true,  true",
            "/reports,               false, true,  true",
            "/reports/export,        false, false, true",
            "/reports/export/x,      false, false, true",
            "/audit/tickets/5,       false, false, true",
            "/kb,                    true,  true,  true",
            "/kb/12,                 true,  true,  true",
            "/tickets/mine,          true,  false, false",
            "/tickets/new,           true,  false, false",
            "/tickets/5/edit,        true,  false, false",
            "/tickets/5/cancel,      true,  false, false",
            "/tickets/5,             true,  true,  true",
            "/tickets/5/attachment,  true,  true,  true",
            "/duty/5,                false, false, true",
            "/profile/pin,           false, true,  true",
            "/profile/pin/clear,     false, true,  true",
            "/profile/password,      true,  true,  true",
            "/admin/locations/3/edit, false, false, true",
            "/profile,               true,  true,  true",
            "/notifications,         true,  true,  true",
            // Module 4: staff change the status; the reporter confirms, reopens and rates.
            "/tickets/5/status,      false, true,  true",
            "/tickets/5/confirm,     true,  false, false",
            "/tickets/5/reopen,      true,  false, false",
            "/tickets/5/rate,        true,  false, false",
            "/admin/workload,        false, false, true",
            "/incidents,             false, true,  true",
            "/incidents/new,         false, true,  true",
            "/incidents/3/link,      false, true,  true",
            "/incidents/3/detach,    false, true,  true",
            "/incidents/3/resolve,   false, true,  true",
            "/ai-actions/4/approve,  false, true,  true",
            // Module 5: comments and notifications are checked in the service; alerts are for staff.
            "/tickets/5/comments,    true,  true,  true",
            "/notifications/4/read,  true,  true,  true",
            "/notifications/read-all, true, true,  true",
            "/alerts,                false, true,  true",
            // Module 6: staff write and edit articles; only an admin publishes or unpublishes.
            "/kb/manage/3/publish,   false, false, true",
            "/kb/manage/3/unpublish, false, false, true",
            "/kb/manage/3/edit,      false, true,  true",
            "/kb/manage/new,         false, true,  true",
    })
    void rulesFollowTheAccessTable(String path, boolean user, boolean technician, boolean admin) {
        PathContainer container = PathContainer.parsePath(path);

        assertThat(RoleGuard.isAllowed(Role.USER, container)).as("USER " + path).isEqualTo(user);
        assertThat(RoleGuard.isAllowed(Role.TECHNICIAN, container)).as("TECHNICIAN " + path).isEqualTo(technician);
        assertThat(RoleGuard.isAllowed(Role.ADMIN, container)).as("ADMIN " + path).isEqualTo(admin);
    }

    @Test
    void wrongRoleGets403AndIsAudited() throws Exception {
        MockHttpServletRequest request = requestAs(new SessionUser(42, "Aina", Role.USER), "/audit");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        verify(audit).log(eq(42L), eq("ACCESS_DENIED"), any(), any(), eq("GET /audit"), eq("127.0.0.1"));
    }

    @Test
    void allowedRolePassesWithoutAudit() throws Exception {
        MockHttpServletRequest request = requestAs(new SessionUser(1, "Admin", Role.ADMIN), "/audit");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request, response, new Object())).isTrue();
        assertThat(response.getStatus()).isEqualTo(200);
        verifyNoInteractions(audit);
    }

    @Test
    void pathParametersCannotDodgeARule() throws Exception {
        MockHttpServletRequest request = requestAs(new SessionUser(42, "Aina", Role.USER), "/admin;x=1/users");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void aSessionIdInTheUrlNeverReachesTheAuditDetail() throws Exception {
        MockHttpServletRequest request = requestAs(new SessionUser(42, "Aina", Role.USER),
                "/admin;x=1/users;jsessionid=ABC123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request, response, new Object())).isFalse();

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(eq(42L), eq("ACCESS_DENIED"), any(), any(), detail.capture(), eq("127.0.0.1"));
        assertThat(detail.getValue()).isEqualTo("GET /admin/users")
                .doesNotContainIgnoringCase("jsessionid").doesNotContain("ABC123").doesNotContain(";");
    }

    @Test
    void missingSessionUserIsDenied() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/kb");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(guard.preHandle(request, response, new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    private static MockHttpServletRequest requestAs(SessionUser user, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.getSession(true).setAttribute(SessionUser.ATTR, user);
        return request;
    }
}
