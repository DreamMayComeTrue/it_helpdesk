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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.CsrfTokens;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.security.VoicePinPolicy;
import com.rootcause.fixdesk.user.ProfileService.PasswordChangeResult;
import com.rootcause.fixdesk.user.ProfileService.VoicePinResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The profile page through MockMvc: real interceptors and template, mocked ProfileService. */
@WebMvcTest(controllers = ProfileController.class)
class ProfileControllerTest {

    private static final String CURRENT = "current-secret-pw";
    private static final String NEW = "brand-new-secret-pw";
    private static final String PIN = "482913";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ProfileService profileService;
    @MockitoBean
    private PasswordService passwordService;
    @MockitoBean
    private VoicePinPolicy voicePinPolicy;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValidAndPasswordsAreLongEnough() {
        stubActive(userService, USER, TECH, ADMIN);
        when(passwordService.validate(anyString())).thenReturn(Optional.empty());
        when(voicePinPolicy.validate(anyString())).thenReturn(Optional.empty());
        when(voicePinPolicy.lengthRule()).thenReturn("6 to 8 digits");
        for (SessionUser who : new SessionUser[] {USER, TECH, ADMIN}) {
            when(profileService.view(who)).thenReturn(profile(who, false));
        }
    }

    private static ProfileView profile(SessionUser who, boolean hasPin) {
        return new ProfileView(who.id(), who.name(), who.name().toLowerCase() + "@utm.my", who.role(),
                who.role() == Role.USER ? "OFF_DUTY" : "ON_DUTY", hasPin, CREATED);
    }

    private static MockHttpServletRequestBuilder passwordChange(MockHttpSession session) {
        return post("/profile/password").session(session).param("_csrf", TOKEN)
                .param("currentPassword", CURRENT).param("newPassword", NEW).param("confirmPassword", NEW);
    }

    // ---- page ----

    @Test
    void profileShowsTheLoggedInUsersOwnNameEmailAndRoleForEveryRole() throws Exception {
        mvc.perform(get("/profile").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/profile"))
                .andExpect(content().string(containsString("aina@utm.my")))
                .andExpect(content().string(containsString("id=\"profile-role\">User</span>")))
                .andExpect(content().string(containsString("1 Dec 2026")))
                .andExpect(content().string(not(containsString("Duty status"))));

        mvc.perform(get("/profile").session(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("farid@utm.my")))
                .andExpect(content().string(containsString("id=\"profile-role\">Technician</span>")))
                .andExpect(content().string(containsString("id=\"profile-duty\">On duty</span>")));

        mvc.perform(get("/profile").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("admin@utm.my")))
                .andExpect(content().string(containsString("id=\"profile-role\">Admin</span>")));

        verify(profileService).view(USER);
        verify(profileService).view(TECH);
        verify(profileService).view(ADMIN);
    }

    @Test
    void anIdInTheRequestDoesNotChooseWhoseProfileIsShown() throws Exception {
        mvc.perform(get("/profile").session(session(USER)).param("id", "1").param("userId", "1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("aina@utm.my")))
                .andExpect(content().string(not(containsString("admin@utm.my"))));

        verify(profileService).view(USER);
        verify(profileService, never()).view(ADMIN);
    }

    @Test
    void profileNeedsALogin() throws Exception {
        mvc.perform(get("/profile")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(profileService);
    }

    @Test
    void thePasswordFormPostsWithACsrfFieldAndEmptyPasswordInputs() throws Exception {
        mvc.perform(get("/profile").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("action=\"/profile/password\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("name=\"currentPassword\"")))
                .andExpect(content().string(containsString("name=\"newPassword\"")))
                .andExpect(content().string(containsString("name=\"confirmPassword\"")));
    }

    @Test
    void aScriptInANameIsEscaped() throws Exception {
        when(profileService.view(USER)).thenReturn(new ProfileView(10, "<script>alert(1)</script>",
                "aina@utm.my", Role.USER, "OFF_DUTY", false, CREATED));

        mvc.perform(get("/profile").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")));
    }

    // ---- change password ----

    @Test
    void aSuccessfulChangeGetsANewSessionIdAndCsrfTokenAndGoesBackToTheProfile() throws Exception {
        when(profileService.changePassword(USER, CURRENT, NEW, "127.0.0.1")).thenReturn(PasswordChangeResult.CHANGED);
        MockHttpSession session = session(USER);
        String idBefore = session.getId();

        mvc.perform(passwordChange(session))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("success"));

        assertThat(session.getId()).as("session id changes with the password").isNotEqualTo(idBefore);
        assertThat(session.getAttribute(CsrfTokens.ATTR)).as("CSRF token is replaced").isNotEqualTo(TOKEN);
        assertThat(session.getAttribute(SessionUser.ATTR)).as("still logged in").isEqualTo(USER);
    }

    @Test
    void aWrongCurrentPasswordIsAFieldErrorAndKeepsTheSession() throws Exception {
        when(profileService.changePassword(USER, CURRENT, NEW, "127.0.0.1"))
                .thenReturn(PasswordChangeResult.WRONG_CURRENT);
        MockHttpSession session = session(USER);
        String idBefore = session.getId();

        mvc.perform(passwordChange(session))
                .andExpect(status().isOk())
                .andExpect(view().name("user/profile"))
                .andExpect(model().attributeHasFieldErrors("passwordForm", "currentPassword"))
                .andExpect(content().string(containsString("Current password is incorrect.")))
                .andExpect(content().string(not(containsString(CURRENT))))
                .andExpect(content().string(not(containsString(NEW))));

        assertThat(session.getId()).isEqualTo(idBefore);
        assertThat(session.getAttribute(CsrfTokens.ATTR)).isEqualTo(TOKEN);
    }

    @Test
    void aLockedPairShowsTooManyAttempts() throws Exception {
        when(profileService.changePassword(USER, CURRENT, NEW, "127.0.0.1")).thenReturn(PasswordChangeResult.LOCKED);

        mvc.perform(passwordChange(session(USER)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/profile"))
                .andExpect(model().attributeErrorCount("passwordForm", 1))
                .andExpect(content().string(containsString("Too many attempts. Try again later.")));
    }

    @Test
    void theSamePasswordAgainIsAFieldErrorOnTheNewPassword() throws Exception {
        when(profileService.changePassword(USER, CURRENT, CURRENT, "127.0.0.1"))
                .thenReturn(PasswordChangeResult.SAME_AS_OLD);

        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("newPassword", CURRENT)
                        .param("confirmPassword", CURRENT))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("passwordForm", "newPassword"))
                .andExpect(content().string(containsString("Choose a password different from the current one.")));
    }

    @Test
    void aShortNewPasswordAndAMismatchedConfirmationAreFieldErrorsAndTheServiceIsNotCalled() throws Exception {
        when(passwordService.validate("short")).thenReturn(Optional.of("Password must be at least 8 characters."));

        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("newPassword", "short")
                        .param("confirmPassword", "different"))
                .andExpect(status().isOk())
                .andExpect(view().name("user/profile"))
                .andExpect(model().attributeHasFieldErrors("passwordForm", "newPassword", "confirmPassword"))
                .andExpect(content().string(containsString("Password must be at least 8 characters.")))
                .andExpect(content().string(containsString("The two passwords do not match.")))
                .andExpect(content().string(containsString("aina@utm.my")));

        verify(profileService, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void blankPasswordFieldsShowTheirMessages() throws Exception {
        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", "").param("newPassword", "").param("confirmPassword", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("passwordForm", "currentPassword", "newPassword",
                        "confirmPassword"))
                .andExpect(content().string(containsString("Enter your current password.")))
                .andExpect(content().string(containsString("Enter a new password.")))
                .andExpect(content().string(containsString("Enter the new password again.")));

        verify(profileService, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void aBlankPasswordOrPinFieldShowsOnlyItsEnterMessageOnce() throws Exception {
        when(passwordService.validate(anyString())).thenReturn(Optional.of("Password must be at least 8 characters."));
        when(voicePinPolicy.validate(anyString())).thenReturn(Optional.of("PIN must be 6 to 8 digits."));

        String password = mvc.perform(post("/profile/password").session(session(TECH)).param("_csrf", TOKEN)
                        .param("currentPassword", "").param("newPassword", "   ").param("confirmPassword", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeErrorCount("passwordForm", 3))
                .andReturn().getResponse().getContentAsString();
        String pin = mvc.perform(post("/profile/pin").session(session(TECH)).param("_csrf", TOKEN)
                        .param("currentPassword", "").param("pin", "").param("confirmPin", " "))
                .andExpect(status().isOk())
                .andExpect(model().attributeErrorCount("pinForm", 3))
                .andReturn().getResponse().getContentAsString();

        for (String once : List.of("Enter your current password.", "Enter a new password.",
                "Enter the new password again.")) {
            assertThat(password.split(java.util.regex.Pattern.quote(once), -1).length - 1).as(once).isEqualTo(1);
        }
        for (String once : List.of("Enter your current password.", "Enter a PIN.", "Enter the PIN again.")) {
            assertThat(pin.split(java.util.regex.Pattern.quote(once), -1).length - 1).as(once).isEqualTo(1);
        }
        assertThat(password).doesNotContain("Password must be at least").doesNotContain("do not match");
        assertThat(pin).doesNotContain("PIN must be 6 to 8 digits.").doesNotContain("do not match");
    }

    @Test
    void aMissingPasswordFieldIsAValidationErrorNotAServerError() throws Exception {
        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("passwordForm", "currentPassword", "newPassword",
                        "confirmPassword"));

        verify(profileService, never()).changePassword(any(), any(), any(), any());
    }

    @Test
    void passwordsAreNotTrimmed() throws Exception {
        when(profileService.changePassword(any(), any(), any(), any())).thenReturn(PasswordChangeResult.CHANGED);

        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", TOKEN)
                        .param("currentPassword", " " + CURRENT).param("newPassword", NEW + " ")
                        .param("confirmPassword", NEW + " "))
                .andExpect(redirectedUrl("/profile"));

        verify(profileService).changePassword(USER, " " + CURRENT, NEW + " ", "127.0.0.1");
    }

    @Test
    void aPasswordChangeWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/profile/password").session(session(USER))
                        .param("currentPassword", CURRENT).param("newPassword", NEW).param("confirmPassword", NEW))
                .andExpect(status().isForbidden());
        mvc.perform(post("/profile/password").session(session(USER)).param("_csrf", "wrong-token")
                        .param("currentPassword", CURRENT).param("newPassword", NEW).param("confirmPassword", NEW))
                .andExpect(status().isForbidden());

        verifyNoInteractions(profileService);
    }

    // ---- voice PIN ----

    private static MockHttpServletRequestBuilder pinChange(MockHttpSession session) {
        return post("/profile/pin").session(session).param("_csrf", TOKEN)
                .param("currentPassword", CURRENT).param("pin", PIN).param("confirmPin", PIN);
    }

    @Test
    void theVoicePinCardIsForStaffOnlyAndStartsWithNoPin() throws Exception {
        mvc.perform(get("/profile").session(session(USER)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("id=\"voice-pin\""))))
                .andExpect(content().string(not(containsString("/profile/pin"))));

        for (SessionUser staff : List.of(TECH, ADMIN)) {
            mvc.perform(get("/profile").session(session(staff)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("id=\"voice-pin\"")))
                    .andExpect(content().string(containsString("id=\"pin-state\">No PIN</span>")))
                    .andExpect(content().string(containsString("action=\"/profile/pin\"")))
                    .andExpect(content().string(containsString("inputmode=\"numeric\" autocomplete=\"off\"")))
                    .andExpect(content().string(containsString("6 to 8 digits")))
                    .andExpect(content().string(containsString("Set PIN")))
                    .andExpect(content().string(not(containsString("/profile/pin/clear"))));
        }
    }

    @Test
    void aPinThatIsSetIsShownOnlyAsSetWithAFormToRemoveIt() throws Exception {
        when(profileService.view(TECH)).thenReturn(profile(TECH, true));

        String html = mvc.perform(get("/profile").session(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"pin-state\">PIN set</span>")))
                .andExpect(content().string(containsString("action=\"/profile/pin/clear\"")))
                .andExpect(content().string(containsString("Change PIN")))
                .andReturn().getResponse().getContentAsString();

        // The logout form of the layout, the password form, the set-PIN form and the remove-PIN form.
        assertThat(html.split("method=\"post\"", -1).length - 1).isEqualTo(4);
        assertThat(html.split("name=\"_csrf\"", -1).length - 1).isEqualTo(4);
    }

    @Test
    void aTechnicianSetsAPinAndGoesBackToTheProfile() throws Exception {
        when(profileService.setVoicePin(TECH, CURRENT, PIN, "127.0.0.1")).thenReturn(VoicePinResult.SET);

        mvc.perform(pinChange(session(TECH)))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("success"));

        verify(profileService).setVoicePin(TECH, CURRENT, PIN, "127.0.0.1");
        verify(voicePinPolicy).validate(PIN);
    }

    @Test
    void aWrongPasswordForThePinIsAFieldErrorAndNothingIsEchoed() throws Exception {
        when(profileService.setVoicePin(TECH, CURRENT, PIN, "127.0.0.1")).thenReturn(VoicePinResult.WRONG_PASSWORD);

        mvc.perform(pinChange(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/profile"))
                .andExpect(model().attributeHasFieldErrors("pinForm", "currentPassword"))
                .andExpect(model().attributeHasNoErrors("passwordForm"))
                .andExpect(content().string(containsString("Current password is incorrect.")))
                .andExpect(content().string(not(containsString(PIN))))
                .andExpect(content().string(not(containsString(CURRENT))));
    }

    @Test
    void aLockedPairCannotSetAPin() throws Exception {
        when(profileService.setVoicePin(TECH, CURRENT, PIN, "127.0.0.1")).thenReturn(VoicePinResult.LOCKED);

        mvc.perform(pinChange(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(model().attributeErrorCount("pinForm", 1))
                .andExpect(content().string(containsString("Too many attempts. Try again later.")));
    }

    @Test
    void aPinThatBreaksTheRuleOrDoesNotMatchIsAFieldErrorAndTheServiceIsNotCalled() throws Exception {
        when(voicePinPolicy.validate("111111")).thenReturn(Optional.of("Choose a PIN that is harder to guess."));

        mvc.perform(post("/profile/pin").session(session(TECH)).param("_csrf", TOKEN)
                        .param("currentPassword", CURRENT).param("pin", "111111").param("confirmPin", "222222"))
                .andExpect(status().isOk())
                .andExpect(view().name("user/profile"))
                .andExpect(model().attributeHasFieldErrors("pinForm", "pin", "confirmPin"))
                .andExpect(content().string(containsString("Choose a PIN that is harder to guess.")))
                .andExpect(content().string(containsString("The two PINs do not match.")))
                .andExpect(content().string(not(containsString("111111"))))
                .andExpect(content().string(not(containsString("222222"))));

        verify(profileService, never()).setVoicePin(any(), any(), any(), any());
    }

    @Test
    void blankPinFieldsShowTheirMessages() throws Exception {
        mvc.perform(post("/profile/pin").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("currentPassword", "").param("pin", " ").param("confirmPin", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("pinForm", "currentPassword", "pin", "confirmPin"))
                .andExpect(content().string(containsString("Enter your current password.")))
                .andExpect(content().string(containsString("Enter a PIN.")))
                .andExpect(content().string(containsString("Enter the PIN again.")));
        mvc.perform(post("/profile/pin").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("pinForm", "currentPassword", "pin", "confirmPin"));

        verify(profileService, never()).setVoicePin(any(), any(), any(), any());
    }

    @Test
    void staffRemoveTheirOwnPin() throws Exception {
        mvc.perform(post("/profile/pin/clear").session(session(TECH)).param("_csrf", TOKEN).param("userId", "1"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("success"));

        verify(profileService).clearVoicePin(TECH, "127.0.0.1");
    }

    @Test
    void aUserPostingToThePinRoutesGets403() throws Exception {
        mvc.perform(pinChange(session(USER))).andExpect(status().isForbidden());
        mvc.perform(post("/profile/pin/clear").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isForbidden());

        verifyNoInteractions(profileService);
    }

    @Test
    void pinPostsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/profile/pin").session(session(TECH))
                        .param("currentPassword", CURRENT).param("pin", PIN).param("confirmPin", PIN))
                .andExpect(status().isForbidden());
        mvc.perform(post("/profile/pin/clear").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(post("/profile/pin/clear").session(session(TECH)).param("_csrf", "wrong-token"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(profileService);
    }
}
