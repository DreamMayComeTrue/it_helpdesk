package com.rootcause.fixdesk.workflow;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.LongStream;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Location;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.WebDataBinder;

/** The incident pages through MockMvc: real interceptors and templates, mocked IncidentService. */
@WebMvcTest(controllers = IncidentController.class)
class IncidentControllerTest {

    private static final String IP = "127.0.0.1";
    private static final long INCIDENT_ID = 3;
    private static final String TITLE = "Wi-Fi down in Computer Lab 2";
    private static final String NOTE = "Restarted the access point and checked three laptops.";
    /** Text that would run as markup if a page did not escape it. */
    private static final String HOSTILE = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";
    private static final LocalDateTime NINE = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final Location LAB_2 = new Location(4, "Computer Lab 2", "Block A", false, null, false);
    private static final Location LAB_3 = new Location(5, "Computer Lab 3", "Block A", false, null, false);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private IncidentService incidentService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String path) {
        return post(path).session(session(who)).param("_csrf", TOKEN);
    }

    private static MockHttpServletRequestBuilder getAs(SessionUser who, String path) {
        return get(path).session(session(who));
    }

    private static LinkCandidate candidate(long id) {
        return new LinkCandidate(id, "Wi-Fi keeps dropping #" + id, "OPEN", "Block A - Computer Lab 2", "Network");
    }

    private static Incident incident(String status, String title) {
        return new Incident(INCIDENT_ID, title, LAB_2.id(), status, TECH.id(), NINE,
                Incident.RESOLVED.equals(status) ? NINE.plusHours(2) : null, "Computer Lab 2", "Block A", "Farid");
    }

    /** Ticket 5 can be opened by the viewer; ticket 6 cannot, so it carries no title. */
    private static List<LinkedTicketRow> twoRows() {
        return List.of(new LinkedTicketRow(5, "Wi-Fi keeps dropping", "IN_PROGRESS", "HIGH", "Farid", true),
                new LinkedTicketRow(6, null, "IN_PROGRESS", null, null, false));
    }

    private void theIncidentPageShows(SessionUser who, IncidentDetail detail) {
        when(incidentService.detail(who, INCIDENT_ID)).thenReturn(detail);
    }

    private void anOpenIncident(SessionUser who) {
        theIncidentPageShows(who, new IncidentDetail(incident(Incident.OPEN, TITLE), twoRows(),
                List.of(candidate(7), candidate(8))));
    }

    private void aResolvedIncident(SessionUser who) {
        theIncidentPageShows(who, new IncidentDetail(incident(Incident.RESOLVED, TITLE), twoRows(), List.of()));
    }

    private void theFormOffers(SessionUser who, List<LinkCandidate> candidates) {
        when(incidentService.formOptions(who)).thenReturn(new IncidentFormOptions(List.of(LAB_2, LAB_3), candidates));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    /** The first tag that contains the marker, from its opening bracket to its closing one. */
    private static String tagWith(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as("the page contains " + marker).isNotNegative();
        return html.substring(html.lastIndexOf('<', at), html.indexOf('>', at) + 1);
    }

    /** The element with this id, up to the end of its section, form or table row. */
    private static String section(String html, String id) {
        int start = html.indexOf("id=\"" + id + "\"");
        assertThat(start).as("the page has #" + id).isNotNegative();
        int end = html.indexOf("</section>", start);
        return html.substring(start, end < 0 ? html.length() : end);
    }

    private static int count(String html, String needle) {
        Matcher matcher = Pattern.compile(Pattern.quote(needle)).matcher(html);
        int found = 0;
        while (matcher.find()) {
            found++;
        }
        return found;
    }

    private void nothingWasChanged() {
        verify(incidentService, never()).create(any(), any(), any(), any(), any());
        verify(incidentService, never()).link(any(), anyLong(), anyLong(), any());
        verify(incidentService, never()).detach(any(), anyLong(), anyLong(), any());
        verify(incidentService, never()).resolveAll(any(), anyLong(), any(), any());
    }

    // ---- roles (RoleGuard) ----

    @ParameterizedTest
    @ValueSource(strings = {"/incidents", "/incidents/new", "/incidents/3"})
    void aUserCannotOpenAnyIncidentPage(String path) throws Exception {
        mvc.perform(getAs(USER, path)).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET " + path), anyString());
        verifyNoInteractions(incidentService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/incidents/new", "/incidents/3/link", "/incidents/3/detach", "/incidents/3/resolve"})
    void aUserCannotPostToAnyIncidentRoute(String path) throws Exception {
        mvc.perform(postAs(USER, path).param("title", TITLE).param("ticketId", "5").param("resolutionNote", NOTE))
                .andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST " + path), anyString());
        verifyNoInteractions(incidentService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/incidents")).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/incidents/3/resolve").param("_csrf", TOKEN).param("resolutionNote", NOTE))
                .andExpect(redirectedUrl("/login"));

        verifyNoInteractions(incidentService);
    }

    // ---- CSRF ----

    @ParameterizedTest
    @ValueSource(strings = {"/incidents/new", "/incidents/3/link", "/incidents/3/detach", "/incidents/3/resolve"})
    void aPostWithoutTheCsrfTokenIsRefusedBeforeTheServiceIsReached(String path) throws Exception {
        mvc.perform(post(path).session(session(TECH)).param("title", TITLE).param("ticketId", "5")
                        .param("resolutionNote", NOTE))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).session(session(TECH)).param("_csrf", "wrong-token").param("title", TITLE)
                        .param("ticketId", "5").param("resolutionNote", NOTE))
                .andExpect(status().isForbidden());

        verifyNoInteractions(incidentService);
    }

    @Test
    void theChangingRoutesAnswerToPostOnly() throws Exception {
        mvc.perform(getAs(TECH, "/incidents/3/link")).andExpect(status().isMethodNotAllowed());
        mvc.perform(getAs(TECH, "/incidents/3/detach")).andExpect(status().isMethodNotAllowed());
        mvc.perform(getAs(TECH, "/incidents/3/resolve")).andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(incidentService);
    }

    // ---- the list and its suggestions ----

    @Test
    void theListShowsEachIncidentWithItsCountsAndEscapesTheTitle() throws Exception {
        when(incidentService.list(TECH)).thenReturn(List.of(
                new IncidentSummary(3, HOSTILE, Incident.OPEN, NINE, null, "Computer Lab 2", "Block A", "Farid", 4,
                        2),
                new IncidentSummary(2, "Printer queue stuck", Incident.RESOLVED, NINE.minusDays(1), NINE, null, null,
                        "Admin", 1, 0)));
        when(incidentService.suggestions(TECH)).thenReturn(List.of());

        String html = body(getAs(TECH, "/incidents"));

        assertThat(html).contains(HOSTILE_ESCAPED).doesNotContain(HOSTILE);
        assertThat(html).contains("href=\"/incidents/3\"").contains("href=\"/incidents/2\"")
                .contains("href=\"/incidents/new\"");
        assertThat(html).contains("Block A - Computer Lab 2").contains("No location")
                .contains(">Open<").contains(">Resolved<").contains("1 Dec 2026, 09:00").contains("by Farid");
        // Without a suggestion the card is not on the page at all.
        assertThat(html).doesNotContain("incident-suggestions").doesNotContain("Possible incidents");
    }

    @Test
    void anEmptyListSaysSo() throws Exception {
        when(incidentService.list(ADMIN)).thenReturn(List.of());
        when(incidentService.suggestions(ADMIN)).thenReturn(List.of());

        String html = body(getAs(ADMIN, "/incidents"));

        assertThat(html).contains("There are no incidents yet.").doesNotContain("id=\"incidents\"");
    }

    @Test
    void aSuggestionShowsItsTicketsAndAFormThatOnlyOpensTheNewIncidentPage() throws Exception {
        when(incidentService.list(TECH)).thenReturn(List.of());
        when(incidentService.suggestions(TECH)).thenReturn(List.of(new IncidentSuggestion(LAB_2.id(),
                "Block A - Computer Lab 2", "Network", List.of(3L, 4L, 5L), NINE, NINE.plusMinutes(40))));

        String html = body(getAs(TECH, "/incidents"));
        String card = section(html, "incident-suggestions");

        assertThat(card).contains("Possible incidents").contains("Network at Block A - Computer Lab 2")
                .contains("3 tickets").contains("href=\"/tickets/3\"").contains("href=\"/tickets/4\"")
                .contains("href=\"/tickets/5\"").contains("1 Dec 2026, 09:00").contains("1 Dec 2026, 09:40")
                .contains("Create incident from these");
        // A GET form: pressing the button saves nothing, it fills in the form on the next page.
        assertThat(tagWith(card, "<form")).contains("method=\"get\"").contains("action=\"/incidents/new\"");
        assertThat(card).doesNotContain("method=\"post\"").doesNotContain("_csrf");
        assertThat(tagWith(card, "name=\"title\"")).contains("type=\"hidden\"")
                .contains("value=\"Network at Block A - Computer Lab 2\"");
        assertThat(tagWith(card, "name=\"locationId\"")).contains("value=\"4\"");
        assertThat(count(card, "name=\"ticketIds\"")).isEqualTo(3);
        assertThat(card).contains("value=\"3\"").contains("value=\"5\"");
        nothingWasChanged();
    }

    @Test
    void theTextOfASuggestionIsEscaped() throws Exception {
        when(incidentService.list(ADMIN)).thenReturn(List.of());
        when(incidentService.suggestions(ADMIN)).thenReturn(List.of(new IncidentSuggestion(LAB_2.id(),
                "Block A - " + HOSTILE, "Net\"work", List.of(3L, 4L), NINE, NINE)));

        String html = body(getAs(ADMIN, "/incidents"));

        assertThat(html).doesNotContain(HOSTILE).contains(HOSTILE_ESCAPED).doesNotContain("Net\"work");
    }

    // ---- the new-incident form ----

    @Test
    void theEmptyFormOffersTheLocationsAndHasTheCsrfToken() throws Exception {
        theFormOffers(TECH, List.of(candidate(3)));

        String html = body(getAs(TECH, "/incidents/new"));

        assertThat(tagWith(html, "id=\"incident-form\"")).contains("method=\"post\"")
                .contains("action=\"/incidents/new\"");
        assertThat(tagWith(html, "name=\"_csrf\"")).contains("value=\"" + TOKEN + "\"");
        assertThat(tagWith(html, "name=\"title\"")).contains("maxlength=\"150\"").contains("value=\"\"");
        assertThat(html).contains("No single location").contains("Block A - Computer Lab 2")
                .contains("Block A - Computer Lab 3");
        // Nothing was chosen, so no ticket is listed and none would be sent.
        assertThat(html).doesNotContain("selected-tickets").doesNotContain("name=\"ticketIds\"");
        nothingWasChanged();
    }

    @Test
    void aSuggestionFillsInTheFormAndNothingIsSavedYet() throws Exception {
        theFormOffers(TECH, List.of(candidate(3), candidate(4), candidate(5), candidate(8)));

        String html = body(getAs(TECH, "/incidents/new").param("title", "Network at Block A - Computer Lab 2")
                .param("locationId", "4").param("ticketIds", "3", "4", "5"));

        assertThat(tagWith(html, "name=\"title\"")).contains("value=\"Network at Block A - Computer Lab 2\"");
        assertThat(tagWith(html, "value=\"4\"")).contains("selected");
        String chosen = html.substring(html.indexOf("id=\"selected-tickets\""));
        assertThat(count(html, "name=\"ticketIds\"")).isEqualTo(3);
        assertThat(chosen).contains("Wi-Fi keeps dropping #3").contains("Wi-Fi keeps dropping #4")
                .contains("Wi-Fi keeps dropping #5").doesNotContain("Wi-Fi keeps dropping #8");
        nothingWasChanged();
    }

    @Test
    void whatALinkCarriesInIsDroppedWhenItIsNotOffered() throws Exception {
        theFormOffers(TECH, List.of(candidate(3)));

        // Location 99 is not on the list and ticket 9 is not one this technician may link.
        String html = body(getAs(TECH, "/incidents/new").param("title", TITLE).param("locationId", "99")
                .param("ticketIds", "3", "9"));

        assertThat(count(html, "name=\"ticketIds\"")).isEqualTo(1);
        assertThat(html).contains("Wi-Fi keeps dropping #3").doesNotContain("value=\"9\"")
                .doesNotContain("value=\"99\"");
        assertThat(html).doesNotContain("selected=\"selected\"");
        nothingWasChanged();
    }

    @Test
    void aTitleCarriedInByALinkIsEscaped() throws Exception {
        theFormOffers(ADMIN, List.of());

        String html = body(getAs(ADMIN, "/incidents/new").param("title", "\"><script>alert(1)</script>"));

        assertThat(html).doesNotContain("<script>alert(1)").contains("&lt;script&gt;alert(1)");
    }

    @Test
    void aValidFormCreatesTheIncidentAndGoesToItsPage() throws Exception {
        theFormOffers(TECH, List.of(candidate(3), candidate(4), candidate(5)));
        when(incidentService.create(TECH, TITLE, 4L, List.of(3L, 4L, 5L), IP)).thenReturn(INCIDENT_ID);
        theIncidentPageShows(TECH, new IncidentDetail(incident(Incident.OPEN, TITLE), List.of(
                new LinkedTicketRow(3, "a", "OPEN", "HIGH", null, true),
                new LinkedTicketRow(4, "b", "OPEN", "HIGH", null, true),
                new LinkedTicketRow(5, "c", "OPEN", "HIGH", null, true)), List.of()));

        mvc.perform(postAs(TECH, "/incidents/new").param("title", "  " + TITLE + "  ").param("locationId", "4")
                        .param("ticketIds", "3", "4", "5"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", "Incident #3 was created with 3 linked tickets."))
                .andExpect(flash().attribute("error", nullValue()));

        verify(incidentService).create(TECH, TITLE, 4L, List.of(3L, 4L, 5L), IP);
    }

    @Test
    void anIncidentWithoutALocationOrTicketsIsCreatedToo() throws Exception {
        theFormOffers(ADMIN, List.of());
        when(incidentService.create(ADMIN, TITLE, null, List.of(), IP)).thenReturn(INCIDENT_ID);
        theIncidentPageShows(ADMIN, new IncidentDetail(incident(Incident.OPEN, TITLE), List.of(), List.of()));

        mvc.perform(postAs(ADMIN, "/incidents/new").param("title", TITLE).param("locationId", ""))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", "Incident #3 was created."));

        verify(incidentService).create(ADMIN, TITLE, null, List.of(), IP);
    }

    @Test
    void ticketsTheServiceLeftOutAreCountedWithoutNamingThem() throws Exception {
        theFormOffers(TECH, List.of(candidate(3), candidate(4)));
        when(incidentService.create(TECH, TITLE, null, List.of(3L, 4L, 9L), IP)).thenReturn(INCIDENT_ID);
        theIncidentPageShows(TECH, new IncidentDetail(incident(Incident.OPEN, TITLE),
                List.of(new LinkedTicketRow(3, "a", "OPEN", "HIGH", null, true)), List.of()));

        mvc.perform(postAs(TECH, "/incidents/new").param("title", TITLE).param("ticketIds", "3", "4", "9"))
                .andExpect(flash().attribute("success",
                        "Incident #3 was created with 1 linked ticket. 2 tickets could not be linked."));
    }

    @ParameterizedTest
    @CsvSource(value = {"'' | Enter a title.", "'     ' | Enter a title.", "Wifi | Use 5 to 150 characters.",
            "'  Wifi  ' | Use 5 to 150 characters."}, delimiter = '|')
    void aTitleThatIsMissingOrTooShortShowsItsMessageOnTheForm(String title, String message) throws Exception {
        theFormOffers(TECH, List.of(candidate(3)));

        String html = mvc.perform(postAs(TECH, "/incidents/new").param("title", title).param("ticketIds", "3"))
                .andExpect(status().isOk()).andExpect(view().name("workflow/incident-form"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains(message);
        assertThat(tagWith(html, "name=\"title\"")).contains("is-invalid");
        // The chosen ticket is still on the form for the next try.
        assertThat(count(html, "name=\"ticketIds\"")).isEqualTo(1);
        nothingWasChanged();
    }

    @Test
    void aTitleOfMoreThanOneHundredAndFiftyCharactersIsRefusedAndNoTitleAtAllToo() throws Exception {
        theFormOffers(TECH, List.of());

        assertThat(body(postAs(TECH, "/incidents/new").param("title", "x".repeat(151))))
                .contains("Use 5 to 150 characters.");
        assertThat(body(postAs(TECH, "/incidents/new"))).contains("Enter a title.");
        nothingWasChanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"99", "abc", "4 OR 1=1", "-1"})
    void aLocationThatWasNotOfferedIsRefused(String tampered) throws Exception {
        theFormOffers(TECH, List.of());

        String html = body(postAs(TECH, "/incidents/new").param("title", TITLE).param("locationId", tampered));

        assertThat(html).contains("Choose a location from the list.");
        // The conversion error with its class names never reaches the page.
        assertThat(html).doesNotContain("NumberFormatException").doesNotContain("java.lang");
        nothingWasChanged();
    }

    @Test
    void ticketIdsThatAreNotNumbersAreRefusedWithTheNormalMessage() throws Exception {
        theFormOffers(TECH, List.of(candidate(3)));

        String html = body(postAs(TECH, "/incidents/new").param("title", TITLE).param("ticketIds", "3", "abc"));

        assertThat(html).contains("Choose tickets from the list.").doesNotContain("NumberFormatException");
        nothingWasChanged();
    }

    @Test
    void moreThanFiftyTicketsAtOnceAreRefused() throws Exception {
        theFormOffers(ADMIN, List.of());
        String[] ids = LongStream.rangeClosed(1, 51).mapToObj(Long::toString).toArray(String[]::new);

        String html = body(postAs(ADMIN, "/incidents/new").param("title", TITLE).param("ticketIds", ids));

        assertThat(html).contains("Link at most 50 tickets at once.");
        nothingWasChanged();
    }

    @Test
    void aValueTheServiceRefusesShowsAGeneralMessageWithoutDetails() throws Exception {
        theFormOffers(TECH, List.of());
        when(incidentService.create(TECH, TITLE, 4L, List.of(), IP))
                .thenThrow(new IllegalArgumentException("Unknown or hidden location"));

        String html = body(postAs(TECH, "/incidents/new").param("title", TITLE).param("locationId", "4"));

        assertThat(html).contains("This incident could not be saved. Check the form and submit it again.")
                .doesNotContain("Unknown or hidden location");
        assertThat(tagWith(html, "name=\"title\"")).contains("value=\"" + TITLE + "\"");
    }

    @Test
    void extraParametersNeverReachTheService() throws Exception {
        theFormOffers(TECH, List.of());
        when(incidentService.create(TECH, TITLE, null, List.of(), IP)).thenReturn(INCIDENT_ID);
        theIncidentPageShows(TECH, new IncidentDetail(incident(Incident.OPEN, TITLE), List.of(), List.of()));

        mvc.perform(postAs(TECH, "/incidents/new").param("title", TITLE).param("status", "RESOLVED")
                        .param("createdBy", "1").param("id", "9").param("resolvedAt", "2026-12-01T09:00:00"))
                .andExpect(redirectedUrl("/incidents/3"));

        // The creator comes from the session; a new incident is always OPEN.
        verify(incidentService).create(TECH, TITLE, null, List.of(), IP);
    }

    @Test
    void eachBinderAllowsOnlyTheFieldsOfItsForm() {
        IncidentController controller = new IncidentController(incidentService);
        WebDataBinder form = new WebDataBinder(new IncidentForm(), IncidentController.FORM);
        WebDataBinder link = new WebDataBinder(new LinkForm(), IncidentController.LINK_FORM);
        WebDataBinder detach = new WebDataBinder(new DetachForm(), IncidentController.DETACH_FORM);
        WebDataBinder resolve = new WebDataBinder(new ResolveIncidentForm(), IncidentController.RESOLVE_FORM);

        controller.bindIncidentFormFieldsOnly(form);
        controller.bindTicketToLinkOnly(link);
        controller.bindTicketToDetachOnly(detach);
        controller.bindResolutionNoteOnly(resolve);

        assertThat(form.getAllowedFields()).containsExactly("title", "locationId", "ticketIds");
        assertThat(link.getAllowedFields()).containsExactly("ticketId");
        assertThat(detach.getAllowedFields()).containsExactly("ticketId");
        assertThat(resolve.getAllowedFields()).containsExactly("resolutionNote");
        assertThat(form.getBindingErrorProcessor()).isExactlyInstanceOf(ChoiceErrorProcessor.class);
        assertThat(link.getBindingErrorProcessor()).isExactlyInstanceOf(ChoiceErrorProcessor.class);
    }

    // ---- the incident page ----

    @Test
    void theIncidentPageShowsItsTicketsAndTheThreeActions() throws Exception {
        anOpenIncident(TECH);

        String html = body(getAs(TECH, "/incidents/3"));

        assertThat(html).contains("Incident #3").contains(TITLE).contains("Block A - Computer Lab 2")
                .contains("1 Dec 2026, 09:00 by Farid").contains("Not yet");
        assertThat(tagWith(html, "id=\"incident-status\"")).contains("text-bg-primary");

        String tickets = section(html, "linked-tickets");
        assertThat(tickets).contains("href=\"/tickets/5\"").contains("Wi-Fi keeps dropping").contains("In progress")
                .contains(">High<").contains(">Farid<");

        String link = section(html, "link-ticket");
        assertThat(tagWith(link, "<form")).contains("method=\"post\"").contains("action=\"/incidents/3/link\"");
        assertThat(link).contains("name=\"_csrf\"").contains("value=\"7\"").contains("value=\"8\"")
                .contains("#7 Wi-Fi keeps dropping #7 (Network, Block A - Computer Lab 2, Open)");

        String resolve = section(html, "resolve-incident");
        assertThat(tagWith(resolve, "<form")).contains("method=\"post\"")
                .contains("action=\"/incidents/3/resolve\"");
        assertThat(resolve).contains("name=\"_csrf\"").contains("name=\"resolutionNote\"")
                .contains("maxlength=\"500\"");
        assertThat(html).doesNotContain("id=\"detach-error\"");
    }

    @Test
    void aTicketTheViewerMayNotOpenIsListedByNumberAndStatusOnly() throws Exception {
        anOpenIncident(TECH);

        String tickets = section(body(getAs(TECH, "/incidents/3")), "linked-tickets");

        assertThat(tickets).contains("Ticket #6").doesNotContain("href=\"/tickets/6\"");
        // One Detach form, for ticket 5; ticket 6 has none.
        assertThat(count(tickets, "action=\"/incidents/3/detach\"")).isEqualTo(1);
        assertThat(count(tickets, "name=\"_csrf\"")).isEqualTo(1);
        assertThat(tagWith(tickets, "name=\"ticketId\"")).contains("type=\"hidden\"").contains("value=\"5\"");
        assertThat(tickets).doesNotContain("value=\"6\"");
        assertThat(count(tickets, "In progress")).isEqualTo(2);
    }

    @Test
    void everyTextOnTheIncidentPageIsEscaped() throws Exception {
        theIncidentPageShows(ADMIN, new IncidentDetail(incident(Incident.OPEN, HOSTILE),
                List.of(new LinkedTicketRow(5, HOSTILE, "OPEN", "PENDING", HOSTILE, true)),
                List.of(new LinkCandidate(7, HOSTILE, "OPEN", HOSTILE, HOSTILE))));

        String html = body(getAs(ADMIN, "/incidents/3"));

        assertThat(html).doesNotContain(HOSTILE).contains(HOSTILE_ESCAPED);
    }

    @Test
    void aResolvedIncidentOffersNoLinkAndNoResolveForm() throws Exception {
        aResolvedIncident(ADMIN);

        String html = body(getAs(ADMIN, "/incidents/3"));

        assertThat(tagWith(html, "id=\"incident-status\"")).contains("text-bg-success");
        assertThat(html).contains(">Resolved<").contains("1 Dec 2026, 11:00");
        assertThat(html).doesNotContain("id=\"link-ticket\"").doesNotContain("id=\"resolve-incident\"")
                .doesNotContain("/incidents/3/link").doesNotContain("/incidents/3/resolve");
    }

    @Test
    void anIncidentWithoutTicketsOrCandidatesSaysSo() throws Exception {
        theIncidentPageShows(TECH, new IncidentDetail(incident(Incident.OPEN, TITLE), List.of(), List.of()));

        String html = body(getAs(TECH, "/incidents/3"));

        assertThat(html).contains("No ticket is linked to this incident yet.")
                .contains("There is no open ticket that you can link right now.")
                .doesNotContain("/incidents/3/link");
    }

    @Test
    void aMissingIncidentIs404AndAnIdThatIsNotANumberIsABadRequest() throws Exception {
        when(incidentService.detail(TECH, 99999)).thenThrow(new NotFoundException("Incident not found"));

        mvc.perform(getAs(TECH, "/incidents/99999")).andExpect(status().isNotFound());
        mvc.perform(getAs(TECH, "/incidents/abc")).andExpect(status().isBadRequest());
        mvc.perform(postAs(TECH, "/incidents/99999/link").param("ticketId", "7")).andExpect(status().isNotFound());
        nothingWasChanged();
    }

    // ---- link ----

    @Test
    void anOfferedTicketIsLinkedAndThePageComesBack() throws Exception {
        anOpenIncident(TECH);

        mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", "7"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", "Ticket #7 was linked to this incident."));

        verify(incidentService).link(TECH, INCIDENT_ID, 7, IP);
    }

    @ParameterizedTest
    @CsvSource(value = {"'' | Choose a ticket to link.", "abc | Choose a ticket to link."}, delimiter = '|')
    void aTicketThatIsMissingOrNotANumberShowsItsMessageOnThePage(String ticketId, String message)
            throws Exception {
        anOpenIncident(TECH);

        String html = mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", ticketId))
                .andExpect(status().isOk()).andExpect(view().name("workflow/incident-detail"))
                .andReturn().getResponse().getContentAsString();

        assertThat(section(html, "link-ticket")).contains(message).contains("is-invalid");
        nothingWasChanged();
    }

    @Test
    void linkingToAResolvedIncidentGoesBackWithTheMessage() throws Exception {
        aResolvedIncident(TECH);

        mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", "7"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error", "This incident is already resolved."))
                .andExpect(flash().attribute("success", nullValue()));

        nothingWasChanged();
    }

    @Test
    void aTicketThatWasNotOfferedGoesToTheServiceAndItsRefusalShowsTheSameMessageOnThePage() throws Exception {
        anOpenIncident(TECH);
        // 5 belongs to another technician (the service audits that), 99 does not exist, 6 is in another incident.
        doThrow(new ForbiddenException("No access to this ticket")).when(incidentService).link(TECH, INCIDENT_ID, 5,
                IP);
        doThrow(new NotFoundException("Ticket not found")).when(incidentService).link(TECH, INCIDENT_ID, 99, IP);
        doThrow(new TicketStateException("This ticket already belongs to another incident. Detach it there first."))
                .when(incidentService).link(TECH, INCIDENT_ID, 6, IP);

        for (String ticketId : List.of("5", "99", "6")) {
            String html = mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", ticketId))
                    .andExpect(status().isOk()).andExpect(view().name("workflow/incident-detail"))
                    .andReturn().getResponse().getContentAsString();

            // The same words each time: nothing tells whether the ticket exists or whose it is.
            assertThat(section(html, "link-ticket")).as("ticket " + ticketId)
                    .contains("Choose a ticket from the list.").contains("is-invalid");
            assertThat(html).as("ticket " + ticketId).doesNotContain("No access")
                    .doesNotContain("not found").doesNotContain("another incident");
        }
        // The service was asked each time, so a ticket that is not this person's to work on is on record.
        verify(incidentService).link(TECH, INCIDENT_ID, 5, IP);
        verify(incidentService).link(TECH, INCIDENT_ID, 99, IP);
        verify(incidentService).link(TECH, INCIDENT_ID, 6, IP);
    }

    @Test
    void aTicketThatBecameLinkableSinceThePageWasBuiltIsLinked() throws Exception {
        anOpenIncident(TECH);

        // Not among the choices read for this request, but the service has the last word and accepts it.
        mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", "9"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", "Ticket #9 was linked to this incident."));

        verify(incidentService).link(TECH, INCIDENT_ID, 9, IP);
    }

    @Test
    void whatTheServiceRefusesWhenLinkingComesBackAsAnErrorMessage() throws Exception {
        anOpenIncident(TECH);
        doThrow(new TicketStateException("This ticket or the incident changed just now. Check the incident and try again."))
                .when(incidentService).link(TECH, INCIDENT_ID, 7, IP);
        doThrow(new ForbiddenException("No access to this ticket")).when(incidentService).link(TECH, INCIDENT_ID, 8,
                IP);

        mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", "7"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error",
                        "This ticket or the incident changed just now. Check the incident and try again."));
        mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", "8")).andExpect(status().isForbidden());
    }

    @Test
    void onlyTheTicketFromTheFormAndTheIncidentFromThePathAreUsed() throws Exception {
        anOpenIncident(TECH);

        mvc.perform(postAs(TECH, "/incidents/3/link").param("ticketId", "7").param("incidentId", "9")
                        .param("id", "9").param("actorId", "1"))
                .andExpect(redirectedUrl("/incidents/3"));

        verify(incidentService).link(TECH, INCIDENT_ID, 7, IP);
    }

    // ---- detach ----

    @Test
    void aTicketIsDetachedAndThePageComesBack() throws Exception {
        mvc.perform(postAs(TECH, "/incidents/3/detach").param("ticketId", "5"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", "Ticket #5 was detached. It continues as a normal ticket."));

        verify(incidentService).detach(TECH, INCIDENT_ID, 5, IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc"})
    void aDetachWithoutATicketShowsTheMessageOnThePage(String ticketId) throws Exception {
        anOpenIncident(TECH);

        String html = body(postAs(TECH, "/incidents/3/detach").param("ticketId", ticketId));

        assertThat(tagWith(html, "id=\"detach-error\"")).contains("alert-danger");
        assertThat(html).contains("Choose a ticket to detach.");
        nothingWasChanged();
    }

    @Test
    void whatTheServiceRefusesWhenDetachingComesBackAsAnErrorMessageOrAStatus() throws Exception {
        doThrow(new TicketStateException("This ticket is not linked to this incident."))
                .when(incidentService).detach(TECH, INCIDENT_ID, 7, IP);
        doThrow(new ForbiddenException("No access to this ticket")).when(incidentService).detach(TECH, INCIDENT_ID,
                6, IP);
        doThrow(new NotFoundException("Ticket not found")).when(incidentService).detach(TECH, INCIDENT_ID, 99999,
                IP);

        mvc.perform(postAs(TECH, "/incidents/3/detach").param("ticketId", "7"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error", "This ticket is not linked to this incident."));
        mvc.perform(postAs(TECH, "/incidents/3/detach").param("ticketId", "6")).andExpect(status().isForbidden());
        mvc.perform(postAs(TECH, "/incidents/3/detach").param("ticketId", "99999"))
                .andExpect(status().isNotFound());
    }

    @Test
    void detachingFromAResolvedIncidentComesBackAsAnErrorMessage() throws Exception {
        doThrow(new TicketStateException("This incident is already resolved."))
                .when(incidentService).detach(TECH, INCIDENT_ID, 5, IP);

        mvc.perform(postAs(TECH, "/incidents/3/detach").param("ticketId", "5"))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error", "This incident is already resolved."))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @Test
    void aResolvedIncidentOffersNoDetachButtonAndAnOpenOneDoes() throws Exception {
        aResolvedIncident(ADMIN);
        anOpenIncident(TECH);

        String resolved = body(getAs(ADMIN, "/incidents/3"));
        String open = body(getAs(TECH, "/incidents/3"));

        // The linked tickets are still listed; only the way to take one out is gone.
        assertThat(section(resolved, "linked-tickets")).contains("Wi-Fi keeps dropping")
                .doesNotContain("/incidents/3/detach").doesNotContain(">Detach<");
        assertThat(resolved).doesNotContain("/incidents/3/detach");
        assertThat(count(section(open, "linked-tickets"), "action=\"/incidents/3/detach\"")).isEqualTo(1);
    }

    // ---- resolve all ----

    @Test
    void resolveAllSendsTheTrimmedNoteAndReportsTheResult() throws Exception {
        when(incidentService.resolveAll(TECH, INCIDENT_ID, "Restarted the access point.\nChecked three laptops.", IP))
                .thenReturn(new IncidentResolveResult(2, 0, true));

        mvc.perform(postAs(TECH, "/incidents/3/resolve")
                        .param("resolutionNote", "  Restarted the access point.\r\nChecked three laptops.  "))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", "2 tickets were resolved. The incident is resolved."));
    }

    @ParameterizedTest
    @CsvSource(value = {
            "1 | 0 | 1 ticket was resolved. The incident is resolved.",
            "0 | 0 | 0 tickets were resolved. The incident is resolved.",
            "2 | 1 | 2 tickets were resolved. 1 ticket was skipped because it is not yours to work on. The incident stays open.",
            "0 | 2 | 0 tickets were resolved. 2 tickets were skipped because they are not yours to work on. The incident stays open."},
            delimiter = '|')
    void theMessageSaysHowManyWereResolvedAndSkipped(int resolved, int skipped, String message) throws Exception {
        when(incidentService.resolveAll(TECH, INCIDENT_ID, NOTE, IP))
                .thenReturn(new IncidentResolveResult(resolved, skipped, skipped == 0));

        mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", NOTE))
                .andExpect(flash().attribute("success", message));
    }

    @ParameterizedTest
    @CsvSource(value = {
            "2 | 0 | 2 tickets were resolved. The incident stays open because a linked ticket is still open or in progress.",
            "0 | 0 | 0 tickets were resolved. The incident stays open because a linked ticket is still open or in progress.",
            "1 | 1 | 1 ticket was resolved. 1 ticket was skipped because it is not yours to work on. The incident stays open."},
            delimiter = '|')
    void anIncidentTheDatabaseLeftOpenIsNeverReportedAsResolved(int resolved, int skipped, String message)
            throws Exception {
        // A ticket was linked by somebody else while these were resolved: the UPDATE of the incident matched no row.
        when(incidentService.resolveAll(TECH, INCIDENT_ID, NOTE, IP))
                .thenReturn(new IncidentResolveResult(resolved, skipped, false));

        mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", NOTE))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("success", message));
    }

    @Test
    void ticketsThatChangedWhileResolvingComeBackAsAnErrorMessageAndNotAsTheErrorPage() throws Exception {
        when(incidentService.resolveAll(TECH, INCIDENT_ID, NOTE, IP)).thenThrow(new TicketStateException(
                "The tickets changed while resolving. Nothing was changed; please try again."));

        mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", NOTE))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error",
                        "The tickets changed while resolving. Nothing was changed; please try again."))
                .andExpect(flash().attribute("success", nullValue()));
    }

    @ParameterizedTest
    @CsvSource(value = {"'' | Describe the fix.", "'    ' | Describe the fix.", "ok | Use 5 to 500 characters.",
            "'  abcd  ' | Use 5 to 500 characters."}, delimiter = '|')
    void aNoteThatIsMissingOrTooShortShowsItsMessageOnThePage(String note, String message) throws Exception {
        anOpenIncident(TECH);

        String html = mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", note))
                .andExpect(status().isOk()).andExpect(view().name("workflow/incident-detail"))
                .andReturn().getResponse().getContentAsString();

        assertThat(section(html, "resolve-incident")).contains(message).contains("is-invalid");
        nothingWasChanged();
    }

    @Test
    void aNoteLongerThanFiveHundredCharactersIsRefusedAndOneOfFiveHundredWithLineBreaksIsAccepted()
            throws Exception {
        anOpenIncident(TECH);
        // 248 + CR LF + 250: the browser counts 499, and so does the server.
        String typed = "x".repeat(248) + "\r\n" + "y".repeat(250);
        when(incidentService.resolveAll(eq(TECH), eq(INCIDENT_ID), any(), eq(IP)))
                .thenReturn(new IncidentResolveResult(1, 0, true));

        assertThat(body(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", "x".repeat(501))))
                .contains("Use 5 to 500 characters.");
        verify(incidentService, never()).resolveAll(any(), anyLong(), any(), any());

        mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", typed))
                .andExpect(redirectedUrl("/incidents/3"));
        verify(incidentService).resolveAll(TECH, INCIDENT_ID, "x".repeat(248) + "\n" + "y".repeat(250), IP);
    }

    @Test
    void aBadNoteForAResolvedIncidentGoesBackWithTheMessageBecauseThereIsNoFormToShowItIn() throws Exception {
        aResolvedIncident(TECH);

        mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", ""))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error", "This incident is already resolved."));

        nothingWasChanged();
    }

    @Test
    void whatTheServiceRefusesWhenResolvingComesBackAsAnErrorMessageOrAStatus() throws Exception {
        when(incidentService.resolveAll(TECH, INCIDENT_ID, NOTE, IP))
                .thenThrow(new TicketStateException("This incident is already resolved."));
        when(incidentService.resolveAll(ADMIN, INCIDENT_ID, NOTE, IP))
                .thenThrow(new IllegalArgumentException("The resolution note is missing, too short or too long"));
        when(incidentService.resolveAll(TECH, 99999, NOTE, IP)).thenThrow(new NotFoundException("Incident not found"));

        mvc.perform(postAs(TECH, "/incidents/3/resolve").param("resolutionNote", NOTE))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error", "This incident is already resolved."));
        mvc.perform(postAs(ADMIN, "/incidents/3/resolve").param("resolutionNote", NOTE))
                .andExpect(redirectedUrl("/incidents/3"))
                .andExpect(flash().attribute("error",
                        "The tickets could not be resolved. Check the note and try again."));
        mvc.perform(postAs(TECH, "/incidents/99999/resolve").param("resolutionNote", NOTE))
                .andExpect(status().isNotFound());
    }
}
