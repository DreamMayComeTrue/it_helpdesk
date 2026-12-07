package com.rootcause.fixdesk.user;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** QA edge cases for the duty page: never-set times, errors for an admin, missing and tampered values. */
@WebMvcTest(controllers = DutyStatusController.class)
class DutyStatusControllerQaTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DutyService dutyService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        stubActive(userService, USER, TECH, ADMIN);
        when(dutyService.own(ADMIN)).thenReturn(new StaffDuty(1, "Admin", Role.ADMIN, "OFF_DUTY", null));
        when(dutyService.own(TECH)).thenReturn(new StaffDuty(20, "Farid", Role.TECHNICIAN, "BUSY", null));
        when(dutyService.allActiveStaff(ADMIN)).thenReturn(List.of(
                new StaffDuty(1, "Admin", Role.ADMIN, "OFF_DUTY", null),
                new StaffDuty(20, "Farid", Role.TECHNICIAN, "BUSY", LocalDateTime.of(2026, 12, 1, 9, 0))));
    }

    @Test
    void aStatusThatWasNeverSetRendersForTheOwnCardAndTheTable() throws Exception {
        mvc.perform(get("/duty").session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("not set yet")))
                .andExpect(content().string(containsString("1 Dec 2026, 09:00")));
    }

    @Test
    void anAdminsInvalidOwnStatusComesBackWithTheStaffTableStillThere() throws Exception {
        mvc.perform(post("/duty").session(session(ADMIN)).param("_csrf", TOKEN).param("status", "SLEEPING"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("dutyForm", "status"))
                .andExpect(model().attributeExists("staff"))
                .andExpect(content().string(containsString("Choose a duty status.")))
                .andExpect(content().string(containsString("id=\"staff-duty\"")));
        verify(dutyService, never()).setOwn(any(), any(), any());
    }

    @Test
    void aMissingOrLowerCaseStatusIsTheSameError() throws Exception {
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("dutyForm", "status"));
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN).param("status", "on_leave"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("dutyForm", "status"));
        mvc.perform(post("/duty/20").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/duty"))
                .andExpect(flash().attribute("error", "Choose a duty status."));

        verify(dutyService, never()).setOwn(any(), any(), any());
        verify(dutyService, never()).setFor(any(), anyLong(), any(), any());
    }

    @Test
    void aReasonPostedWithTheStatusIsNeverBoundAnywhere() throws Exception {
        assertThat(DutyForm.class.getDeclaredFields())
                .filteredOn(f -> !java.lang.reflect.Modifier.isStatic(f.getModifiers()))
                .extracting(java.lang.reflect.Field::getName)
                .containsExactly("status");
        mvc.perform(post("/duty").session(session(TECH)).param("_csrf", TOKEN).param("status", "ON_LEAVE")
                        .param("reason", "medical"))
                .andExpect(redirectedUrl("/duty"));
        verify(dutyService).setOwn(TECH, DutyStatus.ON_LEAVE, "127.0.0.1");
    }

    @Test
    void aNonNumericTargetIsABadRequest() throws Exception {
        mvc.perform(post("/duty/abc").session(session(ADMIN)).param("_csrf", TOKEN).param("status", "ON_DUTY"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(dutyService);
    }
}
