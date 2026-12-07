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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** QA edge cases for the admin user pages: boundaries, missing and tampered values, list states. */
@WebMvcTest(controllers = AdminUserController.class)
class AdminUserControllerQaTest {

    private static final String PASSWORD = "first-secret-pw";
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
    void setUp() {
        stubActive(userService, USER, TECH, ADMIN);
        when(passwordService.validate(anyString())).thenReturn(Optional.empty());
    }

    private static MockHttpServletRequestBuilder create(String name, String email) {
        return post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                .param("name", name).param("email", email).param("role", "TECHNICIAN")
                .param("password", PASSWORD).param("confirmPassword", PASSWORD);
    }

    @Test
    void aNameOfExactly100CharactersIsAcceptedAnd101IsNot() throws Exception {
        mvc.perform(create(" " + "n".repeat(100) + " ", "meiling@utm.my")).andExpect(redirectedUrl("/admin/users"));

        mvc.perform(create("n".repeat(101), "meiling@utm.my"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "name"))
                .andExpect(content().string(containsString("Name must be at most 100 characters.")));
    }

    @Test
    void anEmailOver150CharactersIsAFieldError() throws Exception {
        String email = "a".repeat(60) + "@" + "b".repeat(60) + "." + "c".repeat(30) + ".my";
        assertThat(email.length()).isGreaterThan(150);

        mvc.perform(create("Mei Ling", email))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "email"));
        verify(adminUserService, never()).create(any(), any(), any());
    }

    @Test
    void aWhitespaceOnlyNameIsBlank() throws Exception {
        mvc.perform(create("    ", "meiling@utm.my"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "name"))
                .andExpect(content().string(containsString("Enter a name.")));
        verify(adminUserService, never()).create(any(), any(), any());
    }

    @Test
    void aCreateWithNoParametersAtAllIsAFormWithErrorsNotAServerError() throws Exception {
        mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "name", "email", "role", "password",
                        "confirmPassword"));
        verifyNoInteractions(adminUserService);
    }

    @Test
    void aLowerCaseRoleIsTheNormalRoleMessageNotAConversionError() throws Exception {
        mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Mei Ling").param("email", "meiling@utm.my").param("role", "admin")
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "role"))
                .andExpect(content().string(containsString("Choose a role.")))
                .andExpect(content().string(not(containsString("Failed to convert"))));
        verifyNoInteractions(adminUserService);
    }

    @Test
    void aFailedCreateKeepsNameEmailAndRoleButNeverThePassword() throws Exception {
        String html = mvc.perform(post("/admin/users/new").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Mei Ling").param("email", "meiling@utm.my").param("role", "TECHNICIAN")
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD + "x"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "confirmPassword"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("value=\"Mei Ling\"").contains("value=\"meiling@utm.my\"")
                .contains("<option value=\"TECHNICIAN\" selected=\"selected\">Technician</option>")
                .doesNotContain(PASSWORD);
    }

    @Test
    void anEditWithTheRoleLeftOutIsAFieldErrorAndSavesNothing() throws Exception {
        AdminUserEditForm stored = new AdminUserEditForm();
        stored.setName("Farid");
        stored.setEmail("farid@utm.my");
        stored.setRole(Role.TECHNICIAN);
        when(adminUserService.editForm(20)).thenReturn(stored);

        mvc.perform(post("/admin/users/20/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Farid").param("email", "farid@utm.my"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "role"));
        verify(adminUserService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void anEditCannotSmuggleAPasswordThroughTheEditForm() throws Exception {
        mvc.perform(post("/admin/users/20/edit").session(session(ADMIN)).param("_csrf", TOKEN)
                        .param("name", "Farid").param("email", "farid@utm.my").param("role", "TECHNICIAN")
                        .param("password", "smuggled-password").param("confirmPassword", "smuggled-password"))
                .andExpect(redirectedUrl("/admin/users"));

        ArgumentCaptor<AdminUserEditForm> form = ArgumentCaptor.forClass(AdminUserEditForm.class);
        verify(adminUserService).update(eq(ADMIN), eq(20L), form.capture(), any());
        assertThat(form.getValue()).isNotInstanceOf(AdminUserCreateForm.class);
    }

    @Test
    void nonNumericIdsAreBadRequests() throws Exception {
        mvc.perform(get("/admin/users/abc/edit").session(session(ADMIN))).andExpect(status().isBadRequest());
        mvc.perform(post("/admin/users/abc/deactivate").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(adminUserService);
    }

    @Test
    void theListRendersInactiveAccountsWithReactivateAndOwnRowWithoutDeactivate() throws Exception {
        when(adminUserService.list()).thenReturn(List.of(
                new UserSummary(1, "Admin", "admin@utm.my", Role.ADMIN, true, "ON_DUTY", CREATED),
                new UserSummary(2, "Old Admin", "old@utm.my", Role.ADMIN, false, "OFF_DUTY", CREATED),
                new UserSummary(10, "Aina", "aina@utm.my", Role.USER, true, "OFF_DUTY", CREATED)));

        String html = mvc.perform(get("/admin/users").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("/admin/users/1/deactivate")
                .contains("/admin/users/2/reactivate").doesNotContain("/admin/users/2/deactivate")
                .contains("/admin/users/10/deactivate").contains("Inactive").contains("(you)");
    }
}
