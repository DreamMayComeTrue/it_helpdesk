package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStateException;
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

/** Tampered input, boundaries and null fields on the queue, override, assign and workload pages. */
@WebMvcTest(controllers = {QueueController.class, OverrideController.class, AssignmentController.class,
        AiActionController.class})
class TriageWebEdgeCasesQaTest {

    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private QueueService queueService;
    @MockitoBean
    private AiActionService aiActionService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessions() {
        stubActive(userService, USER, TECH, ADMIN);
        TriageTicketSummary t = new TriageTicketSummary(5, "Wi-Fi", "OPEN", "PENDING", null, null, null, null,
                null, null, null, null, NINE);
        when(queueService.overridePage(any(), eq(5L), anyString())).thenReturn(new OverridePage(t, List.of()));
        when(queueService.assignPage(any(), eq(5L), anyString())).thenReturn(new AssignPage(t, List.of(
                new TechnicianOption(20, "Farid", "ON_DUTY", 0, 0))));
    }

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String path) {
        return post(path).session(session(who)).param("_csrf", TOKEN);
    }

    private List<String> fieldMessages(MvcResult result, String form, String field) {
        BindingResult errors = (BindingResult) result.getModelAndView().getModel()
                .get(BindingResult.MODEL_KEY_PREFIX + form);
        return errors.getFieldErrors(field).stream().map(FieldError::getDefaultMessage).toList();
    }

    // ---- override ----

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "high", "URGENT", "LOW|HIGH", "CRITICAL;"})
    void aPriorityOutsideTheList(String priority) throws Exception {
        MvcResult result = mvc.perform(postAs(ADMIN, "/triage/5/override").param("priority", priority)
                        .param("reason", "The dean is waiting."))
                .andExpect(status().isOk()).andReturn();

        assertThat(fieldMessages(result, "overrideForm", "priority")).containsExactly(OverrideForm.PRIORITY_UNKNOWN);
        verify(queueService, never()).override(any(), anyLong(), any(), any(), any());
    }

    @Test
    void aReasonOfSpacesGetsOnlyTheMissingReasonMessage() throws Exception {
        MvcResult result = mvc.perform(postAs(ADMIN, "/triage/5/override").param("priority", "HIGH")
                        .param("reason", "      "))
                .andExpect(status().isOk()).andReturn();

        assertThat(fieldMessages(result, "overrideForm", "reason")).containsExactly(OverrideForm.REASON_REQUIRED);
    }

    @Test
    void aReasonOfExactlyTwoHundredIsAcceptedAndTwoHundredAndOneIsNot() throws Exception {
        mvc.perform(postAs(ADMIN, "/triage/5/override").param("priority", "HIGH").param("reason", "r".repeat(200)))
                .andExpect(redirectedUrl("/triage/queue"));
        verify(queueService).override(any(), eq(5L), eq(Priority.HIGH), eq("r".repeat(200)), anyString());

        MvcResult result = mvc.perform(postAs(ADMIN, "/triage/5/override").param("priority", "HIGH")
                        .param("reason", "r".repeat(201)))
                .andExpect(status().isOk()).andReturn();
        assertThat(fieldMessages(result, "overrideForm", "reason")).containsExactly(OverrideForm.REASON_LENGTH);
    }

    @Test
    void anOverrideOfATicketThatFinishedMeanwhileGoesToTheTicketWithAMessage() throws Exception {
        doThrow(new TicketStateException(QueueServiceImpl.CHANGED_JUST_NOW)).when(queueService)
                .override(any(), eq(5L), any(), any(), any());

        mvc.perform(postAs(ADMIN, "/triage/5/override").param("priority", "LOW").param("reason", "Wrong room."))
                .andExpect(redirectedUrl("/tickets/5"))
                .andExpect(flash().attribute("error", QueueServiceImpl.CHANGED_JUST_NOW));
    }

    @Test
    void anOverrideOfAMissingTicketIs404AndANonNumericIdIs400() throws Exception {
        when(queueService.overridePage(any(), eq(404L), anyString())).thenThrow(new NotFoundException("x"));
        mvc.perform(get("/triage/404/override").session(session(ADMIN))).andExpect(status().isNotFound());
        mvc.perform(get("/triage/abc/override").session(session(ADMIN))).andExpect(status().isBadRequest());
    }

    @Test
    void theOverridePageRendersForAPendingTicketWithEveryOptionalFieldEmpty() throws Exception {
        String html = mvc.perform(get("/triage/5/override").session(session(ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("name=\"_csrf\"");
    }

    // ---- assign ----

    @ParameterizedTest
    @ValueSource(strings = {"abc", "1.5", "99999999999999999999999"})
    void aTechnicianIdThatIsNotANumberGetsTheChooseMessage(String id) throws Exception {
        MvcResult result = mvc.perform(postAs(ADMIN, "/triage/5/assign").param("technicianId", id))
                .andExpect(status().isOk()).andReturn();

        assertThat(fieldMessages(result, "assignForm", "technicianId")).containsExactly(AssignForm.TECHNICIAN_REQUIRED);
        verify(queueService, never()).assign(any(), anyLong(), anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "0", "1", "4", "10"})
    void aTechnicianWhoWasNotOfferedGetsTheFromTheListMessage(String id) throws Exception {
        MvcResult result = mvc.perform(postAs(ADMIN, "/triage/5/assign").param("technicianId", id))
                .andExpect(status().isOk()).andReturn();

        assertThat(fieldMessages(result, "assignForm", "technicianId")).containsExactly(AssignForm.TECHNICIAN_UNKNOWN);
        verify(queueService, never()).assign(any(), anyLong(), anyLong(), any());
    }

    @Test
    void aTicketThatStartedBetweenTheFormAndThePostGoesToTheTicketWithAMessage() throws Exception {
        when(queueService.assignPage(any(), eq(6L), anyString()))
                .thenThrow(new TicketStateException(QueueServiceImpl.ASSIGN_NOT_OPEN));

        mvc.perform(postAs(ADMIN, "/triage/6/assign").param("technicianId", "20"))
                .andExpect(redirectedUrl("/tickets/6"))
                .andExpect(flash().attribute("error", QueueServiceImpl.ASSIGN_NOT_OPEN));
        verify(queueService, never()).assign(any(), eq(6L), anyLong(), any());
    }

    @Test
    void aTechnicianWhoWentOffDutyBetweenTheCheckAndTheUpdateGetsTheFieldMessage() throws Exception {
        doThrow(new IllegalArgumentException("Not an assignable technician")).when(queueService)
                .assign(any(), eq(5L), eq(20L), anyString());

        MvcResult result = mvc.perform(postAs(ADMIN, "/triage/5/assign").param("technicianId", "20"))
                .andExpect(status().isOk()).andReturn();
        assertThat(fieldMessages(result, "assignForm", "technicianId")).containsExactly(AssignForm.TECHNICIAN_UNKNOWN);
    }

    @Test
    void theAssignPageWithNoTechnicianOnDutyRendersAnEmptyState() throws Exception {
        TriageTicketSummary t = new TriageTicketSummary(7, "Wi-Fi", "OPEN", "HIGH", 70, "RULES", "NONE", "Network",
                "Block A - Lab", "Aina", null, null, NINE);
        when(queueService.assignPage(any(), eq(7L), anyString())).thenReturn(new AssignPage(t, List.of()));

        String html = mvc.perform(get("/triage/7/assign").session(session(ADMIN)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain("name=\"technicianId\"");
    }

    // ---- queue and workload ----

    @Test
    void theQueueRendersRowsWithEveryOptionalFieldNullAndEscapesText() throws Exception {
        QueueRowData data = new QueueRowData(3, "<script>alert(1)</script>", "OPEN", "PENDING", null, null,
                "LIFE_SAFETY", true, null, NINE, null, null, null, null, null, null, "<b>reason</b>");
        QueueRow row = new QueueRow(data, 0, 0, WaitingColour.RED, "2 d", true, true);
        when(queueService.queue(any())).thenReturn(new QueueView(List.of(row), List.of(), false, false));

        String html = mvc.perform(get("/triage/queue").session(session(TECH)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<script>alert(1)</script>").doesNotContain("<b>reason</b>")
                .contains("Life safety (unverified)").contains("Being assessed").contains("Red")
                .contains("Shown in arrival order.").contains("You have no tickets in progress.");
    }

    @Test
    void theQueueForAUserIs403AndTheServiceIsNotAsked() throws Exception {
        mvc.perform(get("/triage/queue").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(get("/ai-actions").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/workload").session(session(TECH))).andExpect(status().isForbidden());
        verifyNoInteractions(queueService, aiActionService);
    }

    @Test
    void theWorkloadPageWithNoTechniciansRenders() throws Exception {
        when(queueService.workload(any())).thenReturn(List.of());
        mvc.perform(get("/admin/workload").session(session(ADMIN))).andExpect(status().isOk());
    }

    @Test
    void theAiActionsPageWithNullOptionalColumnsRenders() throws Exception {
        when(aiActionService.visibleTo(any())).thenReturn(List.of(
                new AiActionRow(1, 3, "ASSIGN", "EXPIRED", NINE, NINE.plusMinutes(10), null)));
        mvc.perform(get("/ai-actions").session(session(TECH))).andExpect(status().isOk());
    }
}
