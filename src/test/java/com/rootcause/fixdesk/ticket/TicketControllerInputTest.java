package com.rootcause.fixdesk.ticket;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.validation.BindingErrorProcessor;
import org.springframework.web.bind.WebDataBinder;

/**
 * How the ticket forms treat what was typed: one message per field, line breaks
 * counted as the browser counts them, and an honest message after saving an edit.
 */
@WebMvcTest(controllers = TicketController.class)
class TicketControllerInputTest {

    private static final String PHONE = "07-555 0100";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final String TITLE_BLANK = "Enter a short title.";
    private static final String TITLE_LENGTH = "Title must be 5 to 150 characters.";
    private static final String DESCRIPTION_BLANK = "Describe the problem.";
    private static final String DESCRIPTION_LENGTH = "Description must be 10 to 5000 characters.";

    private static final TicketFormOptions OPTIONS = new TicketFormOptions(
            List.of(new Category(1, "Network"), new Category(2, "Projector / AV")),
            List.of(new Location(4, "Lecture Room 1", "Block A", false, null, false)),
            PHONE);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private TicketService ticketService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void anOpenTicketOfTheUser() {
        stubActive(userService, USER, TECH, ADMIN);
        when(ticketService.newFormOptions()).thenReturn(OPTIONS);
        when(ticketService.editFormOptions(USER, 7, "127.0.0.1")).thenReturn(OPTIONS);
        when(ticketService.editForm(USER, 7, "127.0.0.1")).thenReturn(new TicketEditForm());
        when(ticketService.get(USER, 7, "127.0.0.1")).thenReturn(new TicketView(7, "Projector will not turn on",
                "The ceiling projector shows no light at all.", "OPEN", "PENDING", "NONE", "Projector / AV",
                "Lecture Room 1", "Block A", false, null, "Aina", null, false, true, CREATED, CREATED, true, true,
                false, PHONE));
    }

    private static MockHttpServletRequestBuilder create(String title, String description) {
        return post("/tickets/new").session(session(USER)).param("_csrf", TOKEN)
                .param("title", title).param("description", description)
                .param("categoryId", "2").param("locationId", "4")
                .param("formInDanger", "false").param("formHasAlternative", "true");
    }

    private static MockHttpServletRequestBuilder edit(String title, String description) {
        return post("/tickets/7/edit").session(session(USER)).param("_csrf", TOKEN)
                .param("title", title).param("description", description)
                .param("categoryId", "2").param("locationId", "4");
    }

    private String formWithErrors(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name("ticket/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "description"))
                .andExpect(model().attributeErrorCount("form", 2))
                .andReturn().getResponse().getContentAsString();
    }

    private static int count(String html, String message) {
        return html.split(Pattern.quote(message), -1).length - 1;
    }

    private static void showsOnlyTheEnterMessages(String html) {
        assertThat(count(html, TITLE_BLANK)).as(TITLE_BLANK).isEqualTo(1);
        assertThat(count(html, DESCRIPTION_BLANK)).as(DESCRIPTION_BLANK).isEqualTo(1);
        assertThat(html).doesNotContain(TITLE_LENGTH).doesNotContain(DESCRIPTION_LENGTH);
    }

    private static void showsOnlyTheLengthMessages(String html) {
        assertThat(count(html, TITLE_LENGTH)).as(TITLE_LENGTH).isEqualTo(1);
        assertThat(count(html, DESCRIPTION_LENGTH)).as(DESCRIPTION_LENGTH).isEqualTo(1);
        assertThat(html).doesNotContain(TITLE_BLANK).doesNotContain(DESCRIPTION_BLANK);
    }

    // ---- one message per field ----

    @Test
    void aBlankTitleAndDescriptionOnANewTicketShowOnlyTheirEnterMessage() throws Exception {
        showsOnlyTheEnterMessages(formWithErrors(create("", "")));
        showsOnlyTheEnterMessages(formWithErrors(create("    ", " \r\n \t ")));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aTooShortTitleAndDescriptionOnANewTicketShowOnlyTheirLengthMessage() throws Exception {
        showsOnlyTheLengthMessages(formWithErrors(create("abc", "too short")));
        showsOnlyTheLengthMessages(formWithErrors(create("   abcd   ", "  123456789  ")));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aTooLongTitleAndDescriptionOnANewTicketShowOnlyTheirLengthMessage() throws Exception {
        showsOnlyTheLengthMessages(formWithErrors(create("T".repeat(151), "d".repeat(5001))));

        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void theEditFormShowsOneMessagePerFieldTheSameWay() throws Exception {
        showsOnlyTheEnterMessages(formWithErrors(edit("", "   ")));
        showsOnlyTheLengthMessages(formWithErrors(edit("abc", "too short")));

        verify(ticketService, never()).update(any(), anyLong(), any(), any());
    }

    // ---- line breaks ----

    /** {@code length} characters as the browser counts them: lines of nine letters and one line break. */
    private static String lines(int length) {
        StringBuilder text = new StringBuilder();
        while (text.length() + 10 <= length) {
            text.append("abcdefghi\n");
        }
        // Ends on a letter, so trimming takes nothing away.
        text.setLength(text.length() - 1);
        text.append("x".repeat(length - text.length()));
        return text.toString();
    }

    @Test
    void aDescriptionOfExactlyTheMaximumLengthWithBrowserLineBreaksIsAcceptedAndKeptWithLineFeedsOnly()
            throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);
        String asTyped = lines(5000);
        String asPosted = asTyped.replace("\n", "\r\n");
        assertThat(asTyped).hasSize(5000);
        assertThat(asPosted.length()).as("the posted text is longer than the limit").isGreaterThan(5400);

        mvc.perform(create("Projector will not turn on", asPosted)).andExpect(redirectedUrl("/tickets/5"));

        ArgumentCaptor<TicketForm> form = ArgumentCaptor.forClass(TicketForm.class);
        verify(ticketService).create(eq(USER), form.capture(), any());
        assertThat(form.getValue().getDescription()).isEqualTo(asTyped).doesNotContain("\r");
    }

    @Test
    void oneCharacterMoreThanTheMaximumIsStillRefusedHoweverTheLineBreaksArrive() throws Exception {
        String html = mvc.perform(create("Projector will not turn on", lines(5001).replace("\n", "\r\n")))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "description"))
                .andReturn().getResponse().getContentAsString();

        assertThat(count(html, DESCRIPTION_LENGTH)).isEqualTo(1);
        verify(ticketService, never()).create(any(), any(), any());
    }

    @Test
    void aLoneCarriageReturnBecomesALineFeedToo() throws Exception {
        when(ticketService.create(eq(USER), any(), any())).thenReturn(5L);

        mvc.perform(create("Projector will not turn on", "First line\rSecond line\r\nThird line\nFourth line"))
                .andExpect(redirectedUrl("/tickets/5"));

        ArgumentCaptor<TicketForm> form = ArgumentCaptor.forClass(TicketForm.class);
        verify(ticketService).create(eq(USER), form.capture(), any());
        assertThat(form.getValue().getDescription())
                .isEqualTo("First line\nSecond line\nThird line\nFourth line");
    }

    @Test
    void anEditedDescriptionOfTheMaximumLengthWithBrowserLineBreaksIsAcceptedToo() throws Exception {
        String asTyped = lines(5000);

        mvc.perform(edit("Projector will not turn on", asTyped.replace("\n", "\r\n")))
                .andExpect(redirectedUrl("/tickets/7"));

        ArgumentCaptor<TicketEditForm> form = ArgumentCaptor.forClass(TicketEditForm.class);
        verify(ticketService).update(eq(USER), eq(7L), form.capture(), any());
        assertThat(form.getValue().getDescription()).isEqualTo(asTyped).doesNotContain("\r");
    }

    @Test
    void aCancelReasonOfExactlyTheMaximumLengthWithBrowserLineBreaksIsAcceptedAndKeptWithLineFeedsOnly()
            throws Exception {
        String asTyped = lines(500);

        mvc.perform(post("/tickets/7/cancel").session(session(USER)).param("_csrf", TOKEN)
                        .param("reason", asTyped.replace("\n", "\r\n")))
                .andExpect(redirectedUrl("/tickets/7"));

        verify(ticketService).cancel(USER, 7, asTyped, "127.0.0.1");
    }

    // ---- saving an edit ----

    @Test
    void anEditThatChangedSomethingSaysTheTicketWasUpdated() throws Exception {
        when(ticketService.update(eq(USER), eq(7L), any(), eq("127.0.0.1"))).thenReturn(true);

        mvc.perform(edit("Projector flickers and turns off", "It now turns on, flickers and goes dark."))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "Ticket #7 was updated."));
    }

    @Test
    void anEditThatChangedNothingSaysSoInsteadOfUpdated() throws Exception {
        when(ticketService.update(eq(USER), eq(7L), any(), eq("127.0.0.1"))).thenReturn(false);

        mvc.perform(edit("Projector will not turn on", "The ceiling projector shows no light at all."))
                .andExpect(redirectedUrl("/tickets/7"))
                .andExpect(flash().attribute("success", "No changes to save."))
                .andExpect(flash().attribute("error", nullValue()));

        verify(ticketService).update(eq(USER), eq(7L), any(), eq("127.0.0.1"));
    }

    // ---- the shared error processor ----

    @Test
    void theControllerUsesTheSharedChoiceErrorProcessorAndKeepsNoCopyOfItsOwn() {
        assertThat(TicketController.class.getDeclaredClasses()).isEmpty();

        WebDataBinder binder = new WebDataBinder(new TicketForm(), "form");
        // No other module supplies a panel here: an empty provider.
        new TicketController(ticketService, new StaticListableBeanFactory().getBeanProvider(TicketPagePanel.class))
                .bindTicketFormFieldsOnly(binder);
        BindingErrorProcessor processor = binder.getBindingErrorProcessor();

        assertThat(processor).isExactlyInstanceOf(ChoiceErrorProcessor.class);
    }
}
