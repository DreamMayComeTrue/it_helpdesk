package com.rootcause.fixdesk.ticket;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * QA: blank input bound as null must give a validation message, never a 500; the user's
 * input must come back on the form; line-break-only fields count as empty.
 */
@WebMvcTest(controllers = TicketController.class)
class TicketControllerBlankAsNullQaTest {

    private static final String PHONE = "07-555 0100";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final TicketFormOptions OPTIONS = new TicketFormOptions(
            List.of(new Category(1, "Network"), new Category(2, "Projector / AV")),
            List.of(new Location(4, "Lecture Room 1", "Block A", false, null, false)), PHONE);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        stubActive(userService, USER, TECH, ADMIN);
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(OPTIONS);
        TicketEditForm stored = new TicketEditForm();
        stored.setTitle("Stored title of ticket seven");
        stored.setDescription("Stored description of ticket seven.");
        stored.setCategoryId(1L);
        stored.setLocationId(4L);
        when(ticketService.editForm(USER, 7, "127.0.0.1")).thenReturn(stored);
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(new TicketView(7, "Stored title of ticket seven",
                "Stored description of ticket seven.", "OPEN", "PENDING", "NONE", "Network", "Lecture Room 1",
                "Block A", false, null, "Aina", null, false, true, CREATED, CREATED, true, true, false, PHONE));
    }

    private static int count(String html, String text) {
        return html.split(Pattern.quote(text), -1).length - 1;
    }

    @Test
    void fieldsMadeOnlyOfLineBreaksOnANewTicketAreTreatedAsEmpty() throws Exception {
        String html = mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "\r\n\r\n").param("description", "\r\n\r\n\r\r\n")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeErrorCount("form", 2))
                .andReturn().getResponse().getContentAsString();

        assertThat(count(html, "Enter a short title.")).isEqualTo(1);
        assertThat(count(html, "Describe the problem.")).isEqualTo(1);
        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void anEditWithNoTextParametersAtAllIsAFormWithErrorsNotAServerError() throws Exception {
        mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("categoryId", "2").param("locationId", "4"))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "description"));

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void anEditWithNoParametersAtAllShowsFourMessagesNotAServerError() throws Exception {
        mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title", "description", "categoryId",
                        "locationId"))
                .andExpect(model().attributeErrorCount("form", 4));

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void aFailedEditShowsWhatTheUserTypedNotTheStoredValues() throws Exception {
        String html = mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "abc").param("description", "My new text, line one.\r\nLine two.")
                        .param("categoryId", "2").param("locationId", "4"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("value=\"abc\"").contains("My new text, line one.\nLine two.")
                .doesNotContain("Stored title of ticket seven").doesNotContain("Stored description of ticket seven.");
        assertThat(html).containsPattern("<option value=\"2\" selected=\"selected\"");
    }

    @Test
    void aScriptTypedIntoAFailedFormComesBackEscaped() throws Exception {
        String html = mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "<b>").param("description", "</textarea><script>alert(1)</script>"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("<script>alert(1)</script>").doesNotContain("value=\"<b>\"");
    }

    @Test
    void aTamperedChoiceOnTheEditFormGetsTheNormalMessage() throws Exception {
        String html = mvc.perform(post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector will not turn on")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "abc").param("locationId", "4;DROP"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "categoryId", "locationId"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Choose a category.").contains("Choose a location.")
                .doesNotContain("NumberFormatException").doesNotContain("java.lang")
                .doesNotContain("Failed to convert");
        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void aCancelReasonOfOnlyLineBreaksAndSpacesIsNoReason() throws Exception {
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", " \r\n\r\n \r "))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(ticketService).cancel(USER, 7, null, "127.0.0.1");
    }

    @Test
    void aCancelWithoutAReasonParameterPassesNull() throws Exception {
        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(ticketService).cancel(USER, 7, null, "127.0.0.1");
    }

    @Test
    void aTooLongCancelReasonComesBackOpenWithTheTypedTextAndOneMessage() throws Exception {
        String typed = "x".repeat(250) + "\r\n" + "y".repeat(250);

        String html = mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", typed))
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/detail"))
                .andExpect(model().attributeHasFieldErrors("cancelForm", "reason"))
                .andReturn().getResponse().getContentAsString();

        assertThat(count(html, "Reason must be at most 500 characters.")).isEqualTo(1);
        assertThat(html).contains("x".repeat(250) + "\n" + "y".repeat(250));
        assertThat(html).containsPattern("id=\"cancel-panel\"[^>]*class=\"[^\"]*\\bshow\\b|class=\"[^\"]*\\bshow\\b[^\"]*\"[^>]*id=\"cancel-panel\"");
        verify(ticketService, never()).cancel(any(), anyLong(), anyString(), any());
    }

    @Test
    void aReasonThatIs501WithCrLfButOnly500AsTypedIsAccepted() throws Exception {
        // 499 letters plus one line break: 501 characters as posted, 500 as typed.
        String typed = "a".repeat(250) + "\n" + "b".repeat(249);

        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", typed.replace("\n", "\r\n")))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(ticketService).cancel(USER, 7, typed, "127.0.0.1");
    }

    @Test
    void aDescriptionThatReachesTheMinimumOnlyThroughACrLfIsTooShort() throws Exception {
        // Ten characters as posted, nine as the browser counts them.
        String html = mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "Projector will not turn on").param("description", "abcd\r\nefgh")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "false").param("formHasAlternative", "true"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "description"))
                .andExpect(model().attributeErrorCount("form", 1))
                .andReturn().getResponse().getContentAsString();

        assertThat(count(html, "Description must be 10 to 5000 characters.")).isEqualTo(1);
        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void theTitleKeepsNoCarriageReturnsFromTheEdgesButIsNotRewrittenInside() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);

        mvc.perform(post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                        .param("title", "\r\n Projector broken \r\n")
                        .param("description", "The ceiling projector shows no light at all.")
                        .param("categoryId", "2").param("locationId", "4")
                        .param("formInDanger", "true").param("formHasAlternative", "false"))
                .andExpect(redirectedUrl("/tickets/5"));

        org.mockito.ArgumentCaptor<TicketForm> form = org.mockito.ArgumentCaptor.forClass(TicketForm.class);
        verify(ticketService).create(eq(USER), form.capture(), any());
        assertThat(form.getValue().getTitle()).isEqualTo("Projector broken");
    }
}
