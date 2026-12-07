package com.rootcause.fixdesk.user;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.config.AppProperties;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.security.VoicePinPolicy;
import com.rootcause.fixdesk.security.VoicePinProperties;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * QA edge cases for the profile page with the REAL VoicePinPolicy (6 to 8) and the REAL
 * PasswordService length rule (8), so the controller's own validation is exercised end to end.
 */
@WebMvcTest(controllers = ProfileController.class)
@Import(ProfileControllerQaTest.RealPolicies.class)
class ProfileControllerQaTest {

    private static final String CURRENT = "current-secret-pw";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @TestConfiguration
    static class RealPolicies {
        @Bean
        VoicePinPolicy voicePinPolicy() {
            return new VoicePinPolicy(new VoicePinProperties(6, 8));
        }

        @Bean
        PasswordService passwordService() {
            return new PasswordService(new AppProperties(new AppProperties.Uploads("uploads"),
                    new AppProperties.Security(5, 15, 8)));
        }
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ProfileService profileService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        stubActive(userService, USER, TECH, ADMIN);
        for (SessionUser who : new SessionUser[] {USER, TECH, ADMIN}) {
            when(profileService.view(who)).thenReturn(new ProfileView(who.id(), who.name(), "x@utm.my", who.role(),
                    who.role() == Role.USER ? "OFF_DUTY" : "ON_DUTY", false, CREATED));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"12a456", "12345", "123456789", "111111", "123456", "654321", " 482913",
            "٤٨٢٩١٣", "４８２９１３"})
    void aPinThatBreaksTheRealPolicyIsAFieldErrorAndIsNeverEchoed(String pin) throws Exception {
        String html = mvc.perform(post("/profile/pin").session(session(TECH)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("pin", pin).param("confirmPin", pin))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("pinForm", "pin"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("value=\"" + pin + "\"").doesNotContain(CURRENT);
        verify(profileService, never()).setVoicePin(any(), any(), any(), any());
    }

    @Test
    void aGoodPinOfSixAndOfEightDigitsReachesTheService() throws Exception {
        when(profileService.setVoicePin(any(), any(), any(), any())).thenReturn(ProfileService.VoicePinResult.SET);
        for (String pin : new String[] {"482913", "48291375"}) {
            mvc.perform(post("/profile/pin").session(session(ADMIN)).param("_csrf", TOKEN)
                            .param("currentPassword", CURRENT).param("pin", pin).param("confirmPin", pin))
                    .andExpect(status().is3xxRedirection());
            verify(profileService).setVoicePin(ADMIN, CURRENT, pin, "127.0.0.1");
        }
    }

    @Test
    void aNewPasswordOfSevenCharactersIsAFieldErrorAndEightIsAccepted() throws Exception {
        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("newPassword", "1234567")
                        .param("confirmPassword", "1234567"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("passwordForm", "newPassword"))
                .andExpect(content().string(containsString("Password must be at least 8 characters.")))
                .andExpect(content().string(not(containsString("1234567\""))));
        verify(profileService, never()).changePassword(any(), any(), any(), any());

        when(profileService.changePassword(any(), any(), any(), any()))
                .thenReturn(ProfileService.PasswordChangeResult.CHANGED);
        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("newPassword", "12345678")
                        .param("confirmPassword", "12345678"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void aNewPasswordOver72BytesIsAFieldError() throws Exception {
        // 25 three-byte characters = 75 bytes: BCrypt would silently ignore the tail.
        String longPassword = "汉".repeat(25);
        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("newPassword", longPassword)
                        .param("confirmPassword", longPassword))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("passwordForm", "newPassword"));
        verify(profileService, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void aMissingConfirmPinIsAFieldErrorNotAServerError() throws Exception {
        mvc.perform(post("/profile/pin").session(session(TECH)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("pin", "482913"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("pinForm", "confirmPin"))
                .andExpect(content().string(containsString("Enter the PIN again.")));
        verify(profileService, never()).setVoicePin(any(), any(), any(), any());
    }

    @Test
    void aPinFormErrorDoesNotPutErrorsOnThePasswordForm() throws Exception {
        String html = mvc.perform(post("/profile/pin").session(session(TECH)).param("_csrf", TOKEN)
                        .param("currentPassword", "").param("pin", "482913").param("confirmPin", "482914"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasNoErrors("passwordForm"))
                .andReturn().getResponse().getContentAsString();

        String passwordCard = html.substring(html.indexOf("id=\"change-password\""), html.indexOf("id=\"voice-pin\""));
        assertThat(passwordCard).doesNotContain("is-invalid");
        assertThat(html).contains("The two PINs do not match.");
    }
}
