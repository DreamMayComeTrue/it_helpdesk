package com.rootcause.fixdesk.workflow;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Location;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;

/** Tampered ids, numbers and text on the Module 4 routes, through the real interceptors. */
@WebMvcTest(controllers = {StatusController.class, IncidentController.class})
class WorkflowWebEdgeCasesQaTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 7, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private StatusService statusService;
    @MockitoBean
    private IncidentService incidentService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessions() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String path) {
        return post(path).session(session(who)).param("_csrf", TOKEN);
    }

    private static List<String> flashFieldMessages(MvcResult result, String form, String field) {
        BindingResult errors = (BindingResult) result.getFlashMap().get(BindingResult.MODEL_KEY_PREFIX + form);
        assertThat(errors).isNotNull();
        return errors.getFieldErrors(field).stream().map(FieldError::getDefaultMessage).toList();
    }

    // ---- ids in the path ----

    @ParameterizedTest
    @ValueSource(strings = {"abc", "99999999999999999999", "1.5"})
    void aTicketIdThatIsNotANumberIsABadRequestAndTheServiceIsNotCalled(String id) throws Exception {
        mvc.perform(postAs(TECH, "/tickets/" + id + "/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().isBadRequest());
        mvc.perform(postAs(USER, "/tickets/" + id + "/rate").param("rating", "3"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(statusService);
    }

    @Test
    void aTicketIdThatDoesNotExistIsA404() throws Exception {
        doThrow(new NotFoundException("Ticket not found")).when(statusService)
                .changeStatus(any(), eq(-1L), any(), any(), any());

        mvc.perform(postAs(TECH, "/tickets/-1/status").param("toStatus", "IN_PROGRESS"))
                .andExpect(status().isNotFound());
    }

    @Test
    void anIncidentIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(get("/incidents/abc").session(session(TECH))).andExpect(status().isBadRequest());
        mvc.perform(postAs(TECH, "/incidents/abc/resolve").param("resolutionNote", "Restarted it."))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(incidentService);
    }

    // ---- values in the form ----

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "", "0", "6", "-1", "99999999999", "five"})
    void aTamperedRatingShowsTheOneRatingMessage(String rating) throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", rating))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(flashFieldMessages(result, "rateForm", "rating")).containsExactly(RateForm.RATING_REQUIRED);
        verifyNoInteractions(statusService);
    }

    @Test
    void aRatingWithSurroundingSpacesIsAccepted() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/rate").param("rating", " 4 "))
                .andExpect(redirectedUrl("/tickets/7"));
        verify(statusService).rate(any(), eq(7L), eq(4), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"resolved", "OPEN", "CANCELLED", "IN_PROGRESS ", "RESOLVED|CLOSED"})
    void aStatusOutsideTheAllowList(String to) throws Exception {
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", to)
                        .param("note", "Replaced the lamp."))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        // A trailing space is trimmed by the binder and then accepted; everything else is refused.
        if (to.equals("IN_PROGRESS ")) {
            verify(statusService).changeStatus(any(), eq(7L), eq(TicketStatus.IN_PROGRESS), any(), any());
        } else {
            assertThat(flashFieldMessages(result, "statusForm", "toStatus")).containsExactly(StatusForm.STATUS_UNKNOWN);
            verifyNoInteractions(statusService);
        }
    }

    @Test
    void aResolveNoteOfOnlySpacesGetsTheFixMessageOnce() throws Exception {
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED")
                        .param("note", "        "))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(flashFieldMessages(result, "statusForm", "note")).containsExactly(StatusForm.NOTE_REQUIRED);
        verifyNoInteractions(statusService);
    }

    @Test
    void aResolveNoteOverFiveHundredGetsOnlyTheLengthMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED")
                        .param("note", "x".repeat(501)))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(flashFieldMessages(result, "statusForm", "note")).containsExactly(StatusForm.NOTE_TOO_LONG);
        verifyNoInteractions(statusService);
    }

    @Test
    void aNoteOfFiveHundredCharactersWithWindowsLineBreaksIsCountedAsTheBrowserCountsIt() throws Exception {
        // 250 x "a" + CRLF = 750 characters as sent, 500 after the line breaks become LF (minus the trailing trim).
        String note = "a\r\n".repeat(250);
        mvc.perform(postAs(TECH, "/tickets/7/status").param("toStatus", "RESOLVED").param("note", note))
                .andExpect(redirectedUrl("/tickets/7"));
        verify(statusService).changeStatus(any(), eq(7L), eq(TicketStatus.RESOLVED), any(), any());
    }

    @Test
    void aReopenReasonOfSpacesShowsTheMissingReasonMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", "     "))
                .andExpect(redirectedUrl("/tickets/7")).andReturn();

        assertThat(flashFieldMessages(result, "reopenForm", "reason")).containsExactly(ReopenForm.REASON_REQUIRED);
        verifyNoInteractions(statusService);
    }

    @Test
    void postingAnAssigneeOrStatusIdsBesideTheFormIsIgnored() throws Exception {
        mvc.perform(postAs(USER, "/tickets/7/reopen").param("reason", "Still dark after ten minutes.")
                        .param("assigneeId", "99").param("reporterId", "1").param("status", "CLOSED"))
                .andExpect(redirectedUrl("/tickets/7"));
        verify(statusService).reopen(any(), eq(7L), eq("Still dark after ten minutes."), any());
    }

    // ---- the incident form prefill (GET) with junk ----

    @Test
    void thePrefillWithJunkParametersRendersTheFormAndDropsWhatIsNotOffered() throws Exception {
        Location lab2 = new Location(2, "Computer Lab 2", "Block A", false, null, false);
        LinkCandidate three = new LinkCandidate(3, "No Wi-Fi in Computer Lab 2", "OPEN",
                "Block A - Computer Lab 2", "Network");
        when(incidentService.formOptions(any())).thenReturn(new IncidentFormOptions(List.of(lab2), List.of(three)));

        mvc.perform(get("/incidents/new").session(session(TECH))
                        .param("title", "<script>alert(1)</script>").param("locationId", "abc")
                        .param("ticketIds", "3").param("ticketIds", "xyz").param("ticketIds", "999"))
                .andExpect(status().isOk());

        MvcResult ok = mvc.perform(get("/incidents/new").session(session(TECH))
                        .param("title", "Network at Lab 2").param("locationId", "77")
                        .param("ticketIds", "3").param("ticketIds", "999").param("ticketIds", "3"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("selectedTickets"))
                .andReturn();
        IncidentForm form = (IncidentForm) ok.getModelAndView().getModel().get("form");
        assertThat(form.getLocationId()).as("a location that is not offered is dropped").isNull();
        assertThat(form.getTicketIds()).containsExactly(3L);
        assertThat(ok.getResponse().getContentAsString()).doesNotContain("<script>alert(1)</script>");
    }

    @Test
    void creatingWithATamperedLocationIsRefusedOnThePage() throws Exception {
        when(incidentService.formOptions(any())).thenReturn(new IncidentFormOptions(List.of(), List.of()));

        mvc.perform(postAs(ADMIN, "/incidents/new").param("title", "Network at Lab 2").param("locationId", "8"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "locationId"));
        verify(incidentService, org.mockito.Mockito.never()).create(any(), any(), any(), any(), any());
    }

    @Test
    void linkingToAMissingIncidentIs404() throws Exception {
        when(incidentService.detail(any(), anyLong())).thenThrow(new NotFoundException("Incident not found"));
        mvc.perform(postAs(TECH, "/incidents/999/link").param("ticketId", "3")).andExpect(status().isNotFound());
    }

    @Test
    void theIncidentPageEscapesTitlesAndShowsNoTitleForTicketsTheViewerMayNotSee() throws Exception {
        Incident incident = new Incident(3, "<b>Outage</b>", null, "OPEN", 1, T0, null, null, null, "<i>Admin</i>");
        when(incidentService.detail(any(), eq(3L))).thenReturn(new IncidentDetail(incident, List.of(
                new LinkedTicketRow(4, null, "IN_PROGRESS", null, null, false),
                new LinkedTicketRow(5, "<script>x()</script>", "OPEN", "PENDING", null, true)), List.of()));

        String html = mvc.perform(get("/incidents/3").session(session(TECH)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<b>Outage</b>").doesNotContain("<script>x()</script>")
                .doesNotContain("<i>Admin</i>").contains("&lt;b&gt;Outage&lt;/b&gt;").contains("Ticket #4")
                .contains("No single location");
    }
}
