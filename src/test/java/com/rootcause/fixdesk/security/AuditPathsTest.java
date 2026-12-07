package com.rootcause.fixdesk.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AuditPathsTest {

    @ParameterizedTest
    @CsvSource({
            // path as requested,                         path as logged
            "/profile/password,                           /profile/password",
            "/profile/password;jsessionid=ABC123,         /profile/password",
            "/profile;jsessionid=ABC123/password,         /profile/password",
            "/admin;x=1/users;jsessionid=ABC123;y=2,      /admin/users",
            "/tickets/5;a=b;c=d/cancel,                   /tickets/5/cancel",
            "/tickets/5/cancel;,                          /tickets/5/cancel",
            "/;jsessionid=ABC123,                         /",
            "/fixdesk/duty/3;JSESSIONID=ABC123,           /fixdesk/duty/3",
            "/,                                           /",
    })
    void everythingFromTheFirstSemicolonOfEachSegmentIsDropped(String requested, String logged) {
        assertThat(AuditPaths.withoutParameters(requested)).isEqualTo(logged);
    }

    @Test
    void aPathWithoutParametersIsReturnedAsItIs() {
        String path = "/tickets/5/edit";

        assertThat(AuditPaths.withoutParameters(path)).isSameAs(path);
    }

    @Test
    void aSegmentThatIsOnlyParametersLeavesNothingOfThemBehind() {
        assertThat(AuditPaths.withoutParameters("/a/;jsessionid=ABC123/b")).isEqualTo("/a//b");
        assertThat(AuditPaths.withoutParameters(";jsessionid=ABC123")).isEmpty();
    }

    @Test
    void noPathAtAllIsAnEmptyString() {
        assertThat(AuditPaths.withoutParameters(null)).isEmpty();
        assertThat(AuditPaths.withoutParameters("")).isEmpty();
    }
}
