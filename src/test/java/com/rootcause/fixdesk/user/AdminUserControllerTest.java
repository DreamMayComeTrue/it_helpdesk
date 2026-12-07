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
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The admin user pages through MockMvc: real interceptors and templates, mocked AdminUserService. */
@WebMvcTest(controllers = AdminUserController.class)
class AdminUserControllerTest {

    private static final String PASSWORD = "first-secret-pw";
    private static final String LAST_ADMIN = "FixDesk must keep at least one active admin.";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AdminUserService adminUserService;
    @MockitoBean
    private PasswordService passwordService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValidAndPasswordsAreLongEnough() {
        stubActive(userService, USER, TECH, ADMIN);
        when(passwordService.validate(anyString())).thenReturn(Optional.empty());
    }

    private static AdminUserEditForm storedTechnician() {
        AdminUserEditForm form = new AdminUserEditForm();
        form.setName("Farid");
        form.setEmail("farid@utm.my");
        form.setRole(Role.TECHNICIAN);
        return form;
    }

    private static MockHttpServletRequestBuilder validCreate(MockHttpSession session) {
        return post("/admin/users/new").session(session).param("_csrf", TOKEN)
                .param("name", "Mei Ling").param("email", "meiling@utm.my").param("role", "TECHNICIAN")
                .param("password", PASSWORD).param("confirmPassword", PASSWORD);
    }

    private static MockHttpServletRequestBuilder validEdit(MockHttpSession session) {
        return post("/admin/users/20/edit").session(session).param("_csrf", TOKEN)
                .param("name", "Farid Hassan").param("email", "farid@utm.my").param("role", "ADMIN");
    }

    // ---- list ----

    @Test
    void listShowsEveryAccountWithItsActions() throws Exception {
        when(adminUserService.list()).thenReturn(List.of(
                new UserSummary(1, "Admin", "admin@utm.my", Role.ADMIN, true, "ON_DUTY", CREATED),
                new UserSummary(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true, "BUSY", CREATED),
                new UserSummary(10, "Aina", "aina@utm.my", Role.USER, false, "OFF_DUTY", CREATED)));

        mvc.perform(get("/admin/users").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-users"))
                .andExpect(content().string(containsString("href=\"/admin/users/new\"")))
                .andExpect(content().string(containsString("farid@utm.my")))
                .andExpect(content().string(containsString(">Technician</span>")))
                .andExpect(content().string(containsString(">Busy</td>")))
                .andExpect(content().string(containsString(">Inactive</span>")))
                .andExpect(content().string(containsString("href=\"/admin/users/20/edit\"")))
                .andExpect(content().string(containsString("action=\"/admin/users/20/deactivate\"")))
                .andExpect(content().string(containsString("action=\"/admin/users/10/reactivate\"")))
                // An inactive account has nothing to deactivate, and the admin's own row has no such button.
                .andExpect(content().string(not(containsString("/admin/users/10/deactivate"))))
                .andExpect(content().string(not(containsString("/admin/users/1/deactivate"))))
                .andExpect(content().string(not(containsString("/admin/users/20/reactivate"))))
                .andExpect(content().string(containsString("(you)")))
                .andExpect(content().string(not(containsString("Delete"))));
    }

    @Test
    void everyActionFormOnTheListCarriesTheCsrfField() throws Exception {
        when(adminUserService.list()).thenReturn(List.of(
                new UserSummary(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true, "BUSY", CREATED),
                new UserSummary(10, "Aina", "aina@utm.my", Role.USER, false, "OFF_DUTY", CREATED)));

        String html = mvc.perform(get("/admin/users").session(session(ADMIN)))
                .andReturn().getResponse().getContentAsString();

        // The logout form of the layout, plus one deactivate and one reactivate form.
        assertThat(html.split("method=\"post\"", -1).length - 1).isEqualTo(3);
        assertThat(html.split("name=\"_csrf\"", -1).length - 1).isEqualTo(3);
    }

    @Test
    void aScriptInANameOrEmailIsEscapedOnTheList() throws Exception {
        when(adminUserService.list()).thenReturn(List.of(new UserSummary(11, "<script>alert(1)</script>",
                "<b>x</b>@utm.my", Role.USER, true, "OFF_DUTY", CREATED)));

        mvc.perform(get("/admin/users").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")))
                .andExpect(content().string(not(containsString("<b>x</b>"))));
    }

    // ---- who may come here ----

    @Test
    void usersAndTechniciansGet403OnEveryAdminUserRoute() throws Exception {
        for (SessionUser other : List.of(USER, TECH)) {
            mvc.perform(get("/admin/users").session(session(other))).andExpect(status().isForbidden());
            mvc.perform(get("/admin/users/new").session(session(other))).andExpect(status().isForbidden());
            mvc.perform(validCreate(session(other))).andExpect(status().isForbidden());
            mvc.perform(get("/admin/users/20/edit").session(session(other))).andExpect(status().isForbidden());
            mvc.perform(validEdit(session(other))).andExpect(status().isForbidden());
            mvc.perform(post("/admin/users/20/deactivate").session(session(other)).param("_csrf", TOKEN))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/admin/users/20/reactivate").session(session(other)).param("_csrf", TOKEN))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/admin/users")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(adminUserService);
    }

    @Test
    void everyPostWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/admin/users/new").session(session(ADMIN))
                        .param("name", "Mei Ling").param("email", "meiling@utm.my").param("role", "TECHNICIAN")
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/20/edit").session(session(ADMIN))
                        .param("name", "Farid Hassan").param("email", "farid@utm.my").param("role", "ADMIN"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/20/deactivate").session(session(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/20/reactivate").session(session(ADMIN)).param("_csrf", "wrong-token"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(adminUserService);
    }

    // ---- create ----

    @Test
    void createFormOffersTheThreeRolesWithNoneChosenAndEmptyPasswordFields() throws Exception {
        mvc.perform(get("/admin/users/new").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-user-form"))
                .andExpect(content().string(containsString("action=\"/admin/users/new\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("<option value=\"USER\">User</option>")))
                .andExpect(content().string(containsString("<option value=\"TECHNICIAN\">Technician</option>")))
                .andExpect(content().string(containsString("<option value=\"ADMIN\">Admin</option>")))
                .andExpect(content().string(containsString("name=\"password\"")))
                .andExpect(content().string(containsString("name=\"confirmPassword\"")))
                .andExpect(content().string(not(containsString("selected"))))
                .andExpect(content().string(not(containsString("name=\"active\""))));
    }

    @Test
    void validCreatePassesTheTrimmedFormAndGoesBackToTheList() throws Exception {
        when(adminUserService.create(eq(ADMIN), any(), eq("127.0.0.1"))).thenReturn(30L);

        mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "  Mei Ling ").param("email", " meiling@utm.my ").param("role", "TECHNICIAN")
                        .param("password", " " + PASSWORD).param("confirmPassword", " " + PASSWORD))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("success"));

        ArgumentCaptor<AdminUserCreateForm> form = ArgumentCaptor.forClass(AdminUserCreateForm.class);
        verify(adminUserService).create(eq(ADMIN), form.capture(), eq("127.0.0.1"));
        assertThat(form.getValue().getName()).isEqualTo("Mei Ling");
        assertThat(form.getValue().getEmail()).isEqualTo("meiling@utm.my");
        assertThat(form.getValue().getRole()).isEqualTo(Role.TECHNICIAN);
        assertThat(form.getValue().getPassword()).as("passwords are not trimmed").isEqualTo(" " + PASSWORD);
    }

    @Test
    void anEmailThatAlreadyHasAnAccountIsAFieldError() throws Exception {
        when(adminUserService.create(eq(ADMIN), any(), eq("127.0.0.1"))).thenThrow(new EmailAlreadyUsedException());

        mvc.perform(validCreate(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-user-form"))
                .andExpect(model().attributeHasFieldErrors("form", "email"))
                .andExpect(content().string(containsString("This email already has an account.")))
                .andExpect(content().string(containsString("value=\"meiling@utm.my\"")))
                .andExpect(content().string(not(containsString(PASSWORD))));
    }

    @Test
    void blankCreateShowsEveryFieldErrorAndSavesNothing() throws Exception {
        mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", " ").param("email", "").param("role", "")
                        .param("password", "").param("confirmPassword", ""))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-user-form"))
                .andExpect(model().attributeHasFieldErrors("form", "name", "email", "role", "password",
                        "confirmPassword"))
                .andExpect(content().string(containsString("Enter a name.")))
                .andExpect(content().string(containsString("Enter an email.")))
                .andExpect(content().string(containsString("Choose a role.")))
                .andExpect(content().string(containsString("Enter a password.")))
                .andExpect(content().string(containsString("Enter the password again.")));

        verify(adminUserService, never()).create(any(), any(), any());
    }

    @Test
    void aBadEmailAShortPasswordAndAMismatchAreFieldErrors() throws Exception {
        when(passwordService.validate("short")).thenReturn(Optional.of("Password must be at least 8 characters."));

        mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "x".repeat(101)).param("email", "not-an-email").param("role", "USER")
                        .param("password", "short").param("confirmPassword", "different"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "name", "email", "password", "confirmPassword"))
                .andExpect(content().string(containsString("Name must be at most 100 characters.")))
                .andExpect(content().string(containsString("Enter a valid email address.")))
                .andExpect(content().string(containsString("Password must be at least 8 characters.")))
                .andExpect(content().string(containsString("The two passwords do not match.")))
                .andExpect(content().string(containsString("<option value=\"USER\" selected=\"selected\">User</option>")));

        verify(adminUserService, never()).create(any(), any(), any());
    }

    @Test
    void aRoleThatDoesNotExistGetsTheNormalMessageNotAConversionError() throws Exception {
        mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Mei Ling").param("email", "meiling@utm.my").param("role", "SUPERUSER")
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "role"))
                .andExpect(model().attributeErrorCount("form", 1))
                .andExpect(content().string(containsString("Choose a role.")))
                .andExpect(content().string(not(containsString("Failed to convert"))))
                .andExpect(content().string(not(containsString("SUPERUSER"))))
                .andExpect(content().string(not(containsString("java.lang"))));

        verify(adminUserService, never()).create(any(), any(), any());
    }

    // ---- edit ----

    @Test
    void editFormShowsTheStoredValuesAndNoPasswordOrActiveField() throws Exception {
        when(adminUserService.editForm(20)).thenReturn(storedTechnician());

        mvc.perform(get("/admin/users/20/edit").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-user-form"))
                .andExpect(content().string(containsString("action=\"/admin/users/20/edit\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("value=\"Farid\"")))
                .andExpect(content().string(containsString("value=\"farid@utm.my\"")))
                .andExpect(content().string(containsString(
                        "<option value=\"TECHNICIAN\" selected=\"selected\">Technician</option>")))
                .andExpect(content().string(containsString("Save changes")))
                .andExpect(content().string(not(containsString("type=\"password\""))))
                .andExpect(content().string(not(containsString("name=\"active\""))))
                .andExpect(content().string(not(containsString("This is your own account."))));
    }

    @Test
    void editFormOfTheAdminsOwnAccountSaysTheRoleCannotBeChanged() throws Exception {
        AdminUserEditForm own = new AdminUserEditForm();
        own.setName("Admin");
        own.setEmail("admin@utm.my");
        own.setRole(Role.ADMIN);
        when(adminUserService.editForm(1)).thenReturn(own);

        mvc.perform(get("/admin/users/1/edit").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This is your own account.")));
    }

    @Test
    void editFormOfAMissingAccountIs404() throws Exception {
        when(adminUserService.editForm(99)).thenThrow(new NotFoundException("User not found"));

        mvc.perform(get("/admin/users/99/edit").session(session(ADMIN))).andExpect(status().isNotFound());
        mvc.perform(post("/admin/users/99/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "").param("email", "x@utm.my").param("role", "USER"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin/users/abc/edit").session(session(ADMIN))).andExpect(status().isBadRequest());
    }

    @Test
    void validEditPassesNameEmailAndRoleAndGoesBackToTheList() throws Exception {
        mvc.perform(validEdit(session(ADMIN)))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("success"));

        ArgumentCaptor<AdminUserEditForm> form = ArgumentCaptor.forClass(AdminUserEditForm.class);
        verify(adminUserService).update(eq(ADMIN), eq(20L), form.capture(), eq("127.0.0.1"));
        assertThat(form.getValue().getName()).isEqualTo("Farid Hassan");
        assertThat(form.getValue().getEmail()).isEqualTo("farid@utm.my");
        assertThat(form.getValue().getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void anEditThatChangedSomethingSaysTheAccountWasUpdated() throws Exception {
        when(adminUserService.update(eq(ADMIN), eq(20L), any(), eq("127.0.0.1"))).thenReturn(true);

        mvc.perform(validEdit(session(ADMIN)))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("success", "The account of Farid Hassan was updated."));
    }

    @Test
    void anEditThatChangedNothingSaysSoInsteadOfUpdated() throws Exception {
        when(adminUserService.update(eq(ADMIN), eq(20L), any(), eq("127.0.0.1"))).thenReturn(false);

        mvc.perform(validEdit(session(ADMIN)))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("success", "No changes to save."))
                .andExpect(flash().attribute("error", nullValue()));

        verify(adminUserService).update(eq(ADMIN), eq(20L), any(), eq("127.0.0.1"));
    }

    @Test
    void aBlankFieldShowsItsEnterMessageOnceAndNoSecondMessage() throws Exception {
        when(passwordService.validate(anyString())).thenReturn(Optional.of("Password must be at least 8 characters."));

        String html = mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "   ").param("email", " ").param("role", "USER")
                        .param("password", "").param("confirmPassword", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeErrorCount("form", 4))
                .andReturn().getResponse().getContentAsString();

        for (String once : List.of("Enter a name.", "Enter an email.", "Enter a password.",
                "Enter the password again.")) {
            assertThat(html.split(java.util.regex.Pattern.quote(once), -1).length - 1).as(once).isEqualTo(1);
        }
        assertThat(html).doesNotContain("must be at most").doesNotContain("Enter a valid email address.")
                .doesNotContain("Password must be at least").doesNotContain("The two passwords do not match.");
    }

    @Test
    void extraPostedFieldsNeverReachTheService() throws Exception {
        mvc.perform(validEdit(session(ADMIN))
                        .param("active", "false").param("passwordHash", "x").param("password", "another-secret-pw")
                        .param("confirmPassword", "another-secret-pw").param("id", "1").param("voicePinHash", "x")
                        .param("dutyStatus", "ON_DUTY"))
                .andExpect(redirectedUrl("/admin/users"));

        ArgumentCaptor<AdminUserEditForm> form = ArgumentCaptor.forClass(AdminUserEditForm.class);
        verify(adminUserService).update(eq(ADMIN), eq(20L), form.capture(), eq("127.0.0.1"));
        // A plain AdminUserEditForm: it has nowhere to put a password, an active flag or an id.
        assertThat(form.getValue()).isNotInstanceOf(AdminUserCreateForm.class);
        assertThat(AdminUserEditForm.class.getDeclaredFields()).extracting(Field::getName)
                .filteredOn(name -> !name.equals("ROLE_REQUIRED"))
                .containsExactlyInAnyOrder("name", "email", "role");
        assertThat(AdminUserCreateForm.class.getDeclaredFields()).extracting(Field::getName)
                .containsExactlyInAnyOrder("password", "confirmPassword");
        verify(adminUserService, never()).deactivate(any(), anyLong(), any());
    }

    @Test
    void aRefusedProtectionRuleOnEditIsShownOnTheForm() throws Exception {
        doThrow(new AdminRuleException(LAST_ADMIN))
                .when(adminUserService).update(eq(ADMIN), eq(20L), any(), eq("127.0.0.1"));

        mvc.perform(validEdit(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-user-form"))
                .andExpect(model().attributeErrorCount("form", 1))
                .andExpect(content().string(containsString(LAST_ADMIN)))
                .andExpect(content().string(containsString("action=\"/admin/users/20/edit\"")))
                .andExpect(content().string(containsString("value=\"Farid Hassan\"")));
    }

    @Test
    void changingTheAdminsOwnRoleIsShownAsRefused() throws Exception {
        doThrow(new AdminRuleException("You cannot change your own role. Ask another admin."))
                .when(adminUserService).update(eq(ADMIN), eq(1L), any(), eq("127.0.0.1"));

        mvc.perform(post("/admin/users/1/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Admin").param("email", "admin@utm.my").param("role", "USER"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("You cannot change your own role. Ask another admin.")));
    }

    @Test
    void anEmailOfAnotherAccountOnEditIsAFieldError() throws Exception {
        doThrow(new EmailAlreadyUsedException())
                .when(adminUserService).update(eq(ADMIN), eq(20L), any(), eq("127.0.0.1"));

        mvc.perform(validEdit(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "email"))
                .andExpect(content().string(containsString("This email already has an account.")));
    }

    @Test
    void invalidEditShowsTheFormAgainAndSavesNothing() throws Exception {
        when(adminUserService.editForm(20)).thenReturn(storedTechnician());

        mvc.perform(post("/admin/users/20/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "").param("email", "not-an-email").param("role", "OWNER"))
                .andExpect(status().isOk())
                .andExpect(view().name("user/admin-user-form"))
                .andExpect(model().attributeHasFieldErrors("form", "name", "email", "role"))
                .andExpect(content().string(containsString("Enter a name.")))
                .andExpect(content().string(containsString("Enter a valid email address.")))
                .andExpect(content().string(containsString("Choose a role.")))
                .andExpect(content().string(containsString("action=\"/admin/users/20/edit\"")));

        verify(adminUserService, never()).update(any(), anyLong(), any(), any());
    }

    // ---- deactivate and reactivate ----

    @Test
    void deactivateAndReactivateGoBackToTheListWithASuccessFlash() throws Exception {
        mvc.perform(post("/admin/users/20/deactivate").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("success"));
        mvc.perform(post("/admin/users/20/reactivate").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attributeExists("success"));

        verify(adminUserService).deactivate(ADMIN, 20, "127.0.0.1");
        verify(adminUserService).reactivate(ADMIN, 20, "127.0.0.1");
    }

    @Test
    void deactivatingTheLastActiveAdminComesBackAsAnErrorFlash() throws Exception {
        doThrow(new AdminRuleException(LAST_ADMIN)).when(adminUserService).deactivate(ADMIN, 2, "127.0.0.1");

        mvc.perform(post("/admin/users/2/deactivate").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("error", LAST_ADMIN))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @Test
    void deactivatingTheAdminsOwnAccountComesBackAsAnErrorFlash() throws Exception {
        doThrow(new AdminRuleException("You cannot deactivate your own account."))
                .when(adminUserService).deactivate(ADMIN, 1, "127.0.0.1");

        mvc.perform(post("/admin/users/1/deactivate").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("error", "You cannot deactivate your own account."));
    }

    @Test
    void deactivatingAMissingAccountIs404() throws Exception {
        doThrow(new NotFoundException("User not found")).when(adminUserService).deactivate(ADMIN, 99, "127.0.0.1");

        mvc.perform(post("/admin/users/99/deactivate").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isNotFound());
    }

    @Test
    void thereIsNoRouteThatDeletesAUser() throws Exception {
        mvc.perform(post("/admin/users/20/delete").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isNotFound());

        verifyNoInteractions(adminUserService);
    }
}
