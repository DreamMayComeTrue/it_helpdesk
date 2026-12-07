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

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The duty status page through MockMvc: real interceptors and template, mocked DutyService. */
@WebMvcTest(controllers = DutyStatusController.class)
class DutyStatusControllerTest {

    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DutyService dutyService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
        when(dutyService.own(TECH)).thenReturn(new StaffDuty(20, "Farid", Role.TECHNICIAN, "ON_DUTY", UPDATED));
        when(dutyService.own(ADMIN)).thenReturn(new StaffDuty(1, "Admin", Role.ADMIN, "OFF_DUTY", null));
        when(dutyService.allActiveStaff(ADMIN)).thenReturn(List.of(
                new StaffDuty(1, "Admin", Role.ADMIN, "OFF_DUTY", null),
                new StaffDuty(20, "Farid", Role.TECHNICIAN, "ON_DUTY", UPDATED),
                new StaffDuty(21, "Mei Ling", Role.TECHNICIAN, "ON_LEAVE", UPDATED)));
    }

    // ---- page ----

    @Test
    void aTechnicianSeesOnlyTheirOwnStatusWithTheCurrentOneSelected() throws Exception {
        mvc.perform(get("/duty").session(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(view().name("user/duty"))
                .andExpect(content().string(containsString("<form action=\"/duty\" method=\"post\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("id=\"status1\" name=\"status\" checked=\"checked\"")))
                .andExpect(content().string(containsString(">On leave</label>")))
                .andExpect(content().string(containsString("since 1 Dec 2026, 09:00")))
                .andExpect(content().string(containsString(
                        "Only your status is stored. Never enter a reason for leave.")))
                .andExpect(content().string(not(containsString("id=\"staff-duty\""))))
                .andExpect(content().string(not(containsString("Mei Ling"))));

        verify(dutyService, never()).allActiveStaff(any());
    }

    @Test
    void anAdminAlsoSeesEveryActiveStaffMemberWithARowForm() throws Exception {
        mvc.perform(get("/duty").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("not set yet")))
                .andExpect(content().string(containsString("id=\"staff-duty\"")))
                .andExpect(content().string(containsString("Mei Ling")))
                .andExpect(content().string(containsString("action=\"/duty/20\"")))
                .andExpect(content().string(containsString("action=\"/duty/21\"")))
                .andExpect(content().string(containsString(
                        "<option value=\"ON_LEAVE\" selected=\"selected\">On leave</option>")))
                .andExpect(content().string(containsString("aria-label=\"Duty status of Mei Ling\"")));
    }

    @Test
    void everyFormOnTheAdminPageCarriesTheCsrfField() throws Exception {
        String html = mvc.perform(get("/duty").session(session(ADMIN)))
                .andReturn().getResponse().getContentAsString();

        // The logout form of the layout, the admin's own form, and one form per staff row.
        assertThat(html.split("method=\"post\"", -1).length - 1).isEqualTo(5);
        assertThat(html.split("name=\"_csrf\"", -1).length - 1).isEqualTo(5);
    }

    @Test
    void thePageHasNoFieldForALeaveReason() throws Exception {
        String html = mvc.perform(get("/duty").session(session(ADMIN)))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<textarea").doesNotContain("type=\"text\"").doesNotContain("name=\"reason\"")
                .doesNotContain("name=\"note\"");
    }

    @Test
    void aScriptInAStaffNameIsEscaped() throws Exception {
        when(dutyService.allActiveStaff(ADMIN)).thenReturn(List.of(
                new StaffDuty(22, "<script>alert(1)</script>", Role.TECHNICIAN, "BUSY", UPDATED)));

        mvc.perform(get("/duty").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")));
    }

    @Test
    void usersCannotOpenOrPostTheDutyPage() throws Exception {
        mvc.perform(get("/duty").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(post("/duty").session(session(USER)).param("_csrf", TOKEN).param("status", "ON_DUTY"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/duty/10").session(session(USER)).param("_csrf", TOKEN).param("status", "ON_DUTY"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/duty")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(dutyService);
    }

    // ---- own status ----

    @Test
    void aTechnicianSetsTheirOwnStatus() throws Exception {
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN).param("status", "ON_LEAVE"))
                .andExpect(redirectedUrl("/duty"))
                .andExpect(flash().attributeExists("success"));

        verify(dutyService).setOwn(TECH, DutyStatus.ON_LEAVE, "127.0.0.1");
        verify(dutyService, never()).setFor(any(), anyLong(), any(), any());
    }

    @Test
    void anIdPostedWithTheOwnFormDoesNotChooseWhoseStatusChanges() throws Exception {
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN).param("status", "BUSY")
                        .param("userId", "1").param("id", "1").param("reason", "sick"))
                .andExpect(redirectedUrl("/duty"));

        verify(dutyService).setOwn(TECH, DutyStatus.BUSY, "127.0.0.1");
        verify(dutyService, never()).setFor(any(), anyLong(), any(), any());
    }

    @Test
    void aStatusThatDoesNotExistIsAValidationErrorAndNothingIsUpdated() throws Exception {
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN).param("status", "SLEEPING"))
                .andExpect(status().isOk())
                .andExpect(view().name("user/duty"))
                .andExpect(model().attributeHasFieldErrors("dutyForm", "status"))
                .andExpect(content().string(containsString("Choose a duty status.")))
                .andExpect(content().string(not(containsString("SLEEPING"))))
                .andExpect(content().string(not(containsString("Failed to convert"))));
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("dutyForm", "status"))
                .andExpect(content().string(containsString("Choose a duty status.")));

        verify(dutyService, never()).setOwn(any(), any(), any());
    }

    // ---- someone else's status (admin) ----

    @Test
    void aTechnicianPostingForSomeoneElseIsStoppedByTheRoleGuard() throws Exception {
        mvc.perform(post("/duty/3").session(session(TECH)).param("_csrf", TOKEN).param("status", "ON_LEAVE"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/duty/20").session(session(TECH)).param("_csrf", TOKEN).param("status", "ON_LEAVE"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(dutyService);
    }

    @Test
    void anAdminSetsTheStatusOfAnotherStaffMember() throws Exception {
        mvc.perform(post("/duty/3").session(session(ADMIN)).param("_csrf", TOKEN).param("status", "ON_LEAVE"))
                .andExpect(redirectedUrl("/duty"))
                .andExpect(flash().attributeExists("success"));

        verify(dutyService).setFor(ADMIN, 3, DutyStatus.ON_LEAVE, "127.0.0.1");
        verify(dutyService, never()).setOwn(any(), any(), any());
    }

    @Test
    void aStatusThatDoesNotExistForSomeoneElseGoesBackWithAnErrorFlash() throws Exception {
        mvc.perform(post("/duty/3").session(session(ADMIN)).param("_csrf", TOKEN).param("status", "SLEEPING"))
                .andExpect(redirectedUrl("/duty"))
                .andExpect(flash().attribute("error", "Choose a duty status."))
                .andExpect(flash().attribute("success", nullValue()));

        verify(dutyService, never()).setFor(any(), anyLong(), any(), any());
    }

    @Test
    void aTargetThatIsNotActiveStaffIs404() throws Exception {
        doThrow(new NotFoundException("No active staff member with this id"))
                .when(dutyService).setFor(ADMIN, 10, DutyStatus.ON_DUTY, "127.0.0.1");

        mvc.perform(post("/duty/10").session(session(ADMIN)).param("_csrf", TOKEN).param("status", "ON_DUTY"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/duty/abc").session(session(ADMIN)).param("_csrf", TOKEN).param("status", "ON_DUTY"))
                .andExpect(status().isBadRequest());
    }

    // ---- CSRF ----

    @Test
    void dutyPostsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/duty").session(session(TECH)).param("status", "ON_LEAVE"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/duty/3").session(session(ADMIN)).param("status", "ON_LEAVE"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/duty/3").session(session(ADMIN)).param("_csrf", "wrong-token").param("status", "ON_LEAVE"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(dutyService);
    }
}
