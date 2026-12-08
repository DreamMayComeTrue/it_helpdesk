package com.rootcause.fixdesk.audit;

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
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The two audit pages through MockMvc: real interceptors and templates, mocked
 * AuditQueryService. Who may open them, what reaches the service, and how the
 * pages show what they are given: stored text always as text, never as markup.
 */
@WebMvcTest(controllers = AuditController.class)
class AuditControllerTest {

    private static final String IP = "127.0.0.1";
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 8, 9, 15, 30);
    private static final String SCRIPT = "<script>alert(1)</script>";
    private static final String ESCAPED_SCRIPT = "&lt;script&gt;alert(1)&lt;/script&gt;";
    private static final String IMG = "<img src=x onerror=alert(1)>";
    private static final String ESCAPED_IMG = "&lt;img src=x onerror=alert(1)&gt;";
    private static final String EMPTY = "No audit entries match these filters.";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuditQueryService auditQueryService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static AuditSearchForm form() {
        return new AuditSearchForm();
    }

    private static List<ActorOption> actors() {
        return List.of(new ActorOption(1, "Noraini Hassan", "ADMIN"), new ActorOption(2, "Farid Rahman", "TECHNICIAN"));
    }

    private static List<String> actions() {
        return List.of("LOGIN_FAILED", "LOGIN_SUCCESS", "TICKET_ASSESSED");
    }

    private static AuditSearchView searchView(AuditSearchForm form, List<AuditRow> rows, boolean hasNext) {
        return new AuditSearchView(AuditFilter.parse(form, TODAY), rows, hasNext, actors(), actions(),
                AuditFilter.ENTITY_TYPES);
    }

    private static AuditRow login() {
        return new AuditRow(31, AT, 2L, "Farid Rahman", "TECHNICIAN", "LOGIN_SUCCESS", "USER", 2L, null, IP);
    }

    private static AuditRow assessed() {
        return new AuditRow(30, AT.minusMinutes(5), null, null, null, "TICKET_ASSESSED", "TICKET", 7L,
                "priority=CRITICAL score=95 source=RULES", null);
    }

    private static AuditRow refused() {
        return new AuditRow(29, AT.minusMinutes(9), 10L, "Aina Zulkifli", "USER", "ACCESS_DENIED", null, null,
                "GET /audit", "10.0.0.7");
    }

    private void searchReturns(AuditSearchView view) {
        when(auditQueryService.search(eq(ADMIN), any(), eq(IP))).thenReturn(view);
    }

    private String searchPage(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("audit/search"))
                .andReturn().getResponse().getContentAsString();
    }

    private String ticketPage(long id) throws Exception {
        return mvc.perform(get("/audit/tickets/" + id).session(session(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(view().name("audit/ticket"))
                .andReturn().getResponse().getContentAsString();
    }

    private static TicketHeader ticket() {
        return new TicketHeader(7, "Someone is stuck in the Block A escalator", "OPEN", "CRITICAL", AT);
    }

    private static TicketHistoryView emptyHistory() {
        return new TicketHistoryView(ticket(), List.of(), List.of(), List.of(), List.of());
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    /** The whole opening tag that carries {@code marker}. */
    private static String tagWith(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as("the page has " + marker).isGreaterThanOrEqualTo(0);
        return html.substring(html.lastIndexOf('<', at), html.indexOf('>', at) + 1);
    }

    /** The element with this id, from its opening tag to the closing tag of that name. */
    private static String element(String html, String id, String name) {
        int at = html.indexOf("id=\"" + id + "\"");
        assertThat(at).as("the page has #" + id).isGreaterThanOrEqualTo(0);
        int from = html.lastIndexOf('<', at);
        return html.substring(from, html.indexOf("</" + name + ">", at));
    }

    /** The address a link with this id goes to, with "&amp;" read as the "&" the browser sees. */
    private static String hrefOf(String html, String id) {
        String tag = tagWith(html, "id=\"" + id + "\"");
        int from = tag.indexOf("href=\"") + 6;
        return tag.substring(from, tag.indexOf('"', from)).replace("&amp;", "&");
    }

    /** No tag that could run something came out of stored text. */
    private static void nothingRuns(String html) {
        assertThat(html).doesNotContain(SCRIPT).doesNotContain(IMG).doesNotContain("<img")
                .doesNotContain("onerror=alert(1)>");
        // The one script of the page is the local Bootstrap bundle of the layout.
        assertThat(count(html, "<script")).isEqualTo(1);
        assertThat(html).contains("<script src=\"/vendor/bootstrap/js/bootstrap.bundle.min.js\"></script>");
    }

    // ---- who may open the pages ----

    @Test
    void anAdminOpensTheSearchPage() throws Exception {
        searchReturns(searchView(form(), List.of(login()), false));

        String html = searchPage(get("/audit"));

        assertThat(html).contains("<h1 class=\"h3 mb-3\">Audit Log</h1>").contains("<title>Audit Log · FixDesk</title>")
                .contains("id=\"audit-table\"");
        verify(auditQueryService).search(eq(ADMIN), any(AuditSearchForm.class), eq(IP));
        // Opening the page is not an entry of the log.
        verifyNoInteractions(auditService);
    }

    @Test
    void aTechnicianAndAUserAreRefusedOnTheSearchPageAndTheAttemptIsRecorded() throws Exception {
        for (SessionUser who : List.of(TECH, USER)) {
            mvc.perform(get("/audit").session(session(who))).andExpect(status().isForbidden());

            verify(auditService).log(eq(who.id()), eq("ACCESS_DENIED"), isNull(), isNull(), eq("GET /audit"),
                    eq(IP));
        }
        verify(auditService, times(2)).log(any(), any(), any(), any(), any(), any());
        // RoleGuard stopped them: the service was never asked.
        verifyNoInteractions(auditQueryService);
    }

    @Test
    void aTechnicianAndAUserAreRefusedOnTheHistoryOfATicketAndTheAttemptIsRecorded() throws Exception {
        for (SessionUser who : List.of(TECH, USER)) {
            mvc.perform(get("/audit/tickets/7").session(session(who))).andExpect(status().isForbidden());

            verify(auditService).log(eq(who.id()), eq("ACCESS_DENIED"), isNull(), isNull(),
                    eq("GET /audit/tickets/7"), eq(IP));
        }
        verifyNoInteractions(auditQueryService);
    }

    @Test
    void aRefusedPersonSeesNothingOfTheLog() throws Exception {
        String html = mvc.perform(get("/audit").session(session(TECH)).param("action", "LOGIN_FAILED"))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();

        assertThat(html).doesNotContain("audit-table").doesNotContain("audit-filter").doesNotContain("LOGIN_FAILED");
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/audit")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/audit").param("action", "LOGIN_FAILED")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/audit/tickets/7")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(auditQueryService, auditService);
    }

    @Test
    void theRefusalOfTheServiceIsThe403PageToo() throws Exception {
        // The second lock, should RoleGuard ever let an admin's session through with another role behind it.
        when(auditQueryService.search(eq(ADMIN), any(), eq(IP)))
                .thenThrow(new ForbiddenException("Only admins read the audit log"));
        when(auditQueryService.ticketHistory(ADMIN, 7, IP))
                .thenThrow(new ForbiddenException("Only admins read the audit log"));

        mvc.perform(get("/audit").session(session(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(get("/audit/tickets/7").session(session(ADMIN))).andExpect(status().isForbidden());
    }

    @Test
    void theHistoryOfAnUnknownTicketIsThe404Page() throws Exception {
        when(auditQueryService.ticketHistory(ADMIN, 999, IP)).thenThrow(new NotFoundException("Ticket not found"));

        mvc.perform(get("/audit/tickets/999").session(session(ADMIN))).andExpect(status().isNotFound());
    }

    @Test
    void anAdminOpensTheHistoryOfATicket() throws Exception {
        when(auditQueryService.ticketHistory(ADMIN, 7, IP)).thenReturn(emptyHistory());

        String html = ticketPage(7);

        assertThat(html).contains("id=\"audit-ticket-header\"")
                .contains("<title>Audit history of ticket #7 · FixDesk</title>");
        verify(auditQueryService).ticketHistory(ADMIN, 7, IP);
        verifyNoInteractions(auditService);
    }

    @Test
    void aTicketIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(get("/audit/tickets/abc").session(session(ADMIN))).andExpect(status().isBadRequest());
        mvc.perform(get("/audit/tickets/7 OR 1=1").session(session(ADMIN))).andExpect(status().isBadRequest());

        verify(auditQueryService, never()).ticketHistory(any(), anyLong(), any());
    }

    @Test
    void bothPagesAreGetsOnly() throws Exception {
        mvc.perform(post("/audit").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/audit/tickets/7").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(auditQueryService);
    }

    // ---- what reaches the service ----

    private AuditSearchForm formTheServiceGot() {
        ArgumentCaptor<AuditSearchForm> form = ArgumentCaptor.forClass(AuditSearchForm.class);
        verify(auditQueryService).search(eq(ADMIN), form.capture(), eq(IP));
        return form.getValue();
    }

    @Test
    void theNineFiltersGoToTheServiceAsTheyArrived() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        searchPage(get("/audit").param("actor", "2").param("action", "LOGIN_FAILED").param("entityType", "USER")
                .param("entityId", "2").param("from", "2026-12-01").param("to", "2026-12-07").param("page", "3")
                .param("size", "25").param("security", "1"));

        AuditSearchForm form = formTheServiceGot();
        assertThat(List.of(form.getActor(), form.getAction(), form.getEntityType(), form.getEntityId(),
                form.getFrom(), form.getTo(), form.getPage(), form.getSize(), form.getSecurity()))
                .containsExactly("2", "LOGIN_FAILED", "USER", "2", "2026-12-01", "2026-12-07", "3", "25", "1");
    }

    @Test
    void theControllerDoesNotCheckAValueThatIsTheWorkOfTheService() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        // Never a 400: a value that is not valid is replaced by its default further on.
        searchPage(get("/audit").param("actor", "abc").param("size", "999").param("page", "-1")
                .param("from", "not-a-date").param("action", SCRIPT));

        AuditSearchForm form = formTheServiceGot();
        assertThat(form.getActor()).isEqualTo("abc");
        assertThat(form.getSize()).isEqualTo("999");
        assertThat(form.getPage()).isEqualTo("-1");
        assertThat(form.getFrom()).isEqualTo("not-a-date");
        assertThat(form.getAction()).isEqualTo(SCRIPT);
    }

    @Test
    void anEmptyFilterArrivesAsNoFilterAndSpacesAroundAValueAreRemoved() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        // The second space is a no-break space.
        searchPage(get("/audit").param("actor", "").param("action", "  ").param("entityType", "  ")
                .param("entityId", " 7 ").param("from", "").param("to", ""));

        AuditSearchForm form = formTheServiceGot();
        assertThat(form.getActor()).isNull();
        assertThat(form.getAction()).isNull();
        assertThat(form.getEntityType()).isNull();
        assertThat(form.getEntityId()).isEqualTo("7");
        assertThat(form.getFrom()).isNull();
        assertThat(form.getTo()).isNull();
    }

    @Test
    void aParameterThatIsNotAFilterIsNeverBound() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        searchPage(get("/audit").param("actorId", "2").param("systemOnly", "true").param("securityOnly", "true")
                .param("errors", "x").param("filter", "x").param("class.module.classLoader", "x")
                .param("limit", "100000").param("offset", "5").param("order", "id ASC"));

        AuditSearchForm form = formTheServiceGot();
        assertThat(List.of(form)).allSatisfy(f -> {
            assertThat(f.getActor()).isNull();
            assertThat(f.getAction()).isNull();
            assertThat(f.getEntityType()).isNull();
            assertThat(f.getEntityId()).isNull();
            assertThat(f.getFrom()).isNull();
            assertThat(f.getTo()).isNull();
            assertThat(f.getPage()).isNull();
            assertThat(f.getSize()).isNull();
            assertThat(f.getSecurity()).isNull();
        });
    }

    // ---- the search page ----

    @Test
    void theFilterFormIsAGetWithItsNineInputsAndNoToken() throws Exception {
        searchReturns(searchView(form(), List.of(login()), false));

        String html = searchPage(get("/audit"));

        String formTag = tagWith(html, "id=\"audit-filter\"");
        assertThat(formTag).startsWith("<form").contains("action=\"/audit\"").contains("method=\"get\"");
        String filter = element(html, "audit-filter", "form");
        for (String name : List.of("actor", "action", "entityType", "entityId", "from", "to", "security", "size")) {
            assertThat(filter).as("the form has " + name).contains("name=\"" + name + "\"");
        }
        // The form starts a new search: it never sends a page number.
        assertThat(filter).doesNotContain("name=\"page\"").doesNotContain("_csrf");
        assertThat(tagWith(html, "name=\"entityId\"")).contains("type=\"number\"").contains("min=\"1\"");
        assertThat(tagWith(html, "name=\"from\"")).contains("type=\"date\"").contains("value=\"2026-11-09\"");
        assertThat(tagWith(html, "name=\"to\"")).contains("type=\"date\"").contains("value=\"2026-12-08\"");
        assertThat(tagWith(html, "name=\"security\"")).contains("type=\"checkbox\"").contains("value=\"1\"")
                .doesNotContain("checked");
        // The one token and the one POST form of the page belong to the log-out button of the layout.
        assertThat(count(html, "name=\"_csrf\"")).isEqualTo(1);
        assertThat(count(html, "method=\"post\"")).isEqualTo(1);
    }

    @Test
    void theChoicesOfTheFiltersAreListedAndTheActorsAreShownWithoutAnEmail() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        String html = searchPage(get("/audit"));

        assertThat(element(html, "audit-actor", "select")).contains("<option value=\"\">Anyone</option>")
                .contains("<option value=\"system\">System / no actor</option>")
                .contains("<option value=\"1\">Noraini Hassan (ADMIN, #1)</option>")
                .contains("<option value=\"2\">Farid Rahman (TECHNICIAN, #2)</option>")
                .doesNotContain("selected");
        assertThat(element(html, "audit-action", "select")).contains("<option value=\"\">Any action</option>")
                .contains("<option value=\"LOGIN_FAILED\">LOGIN_FAILED</option>")
                .contains("<option value=\"TICKET_ASSESSED\">TICKET_ASSESSED</option>");
        String types = element(html, "audit-entity-type", "select");
        assertThat(types).contains("<option value=\"\">Any</option>");
        for (String type : List.of("TICKET", "USER", "INCIDENT", "KB_ARTICLE", "LOCATION", "NOTIFICATION",
                "ESCALATION")) {
            assertThat(types).contains("<option value=\"" + type + "\">" + type + "</option>");
        }
        assertThat(count(types, "<option")).isEqualTo(8);
        assertThat(element(html, "audit-size", "select")).contains("<option value=\"25\">25</option>")
                .contains("<option value=\"50\" selected=\"selected\">50</option>")
                .contains("<option value=\"100\">100</option>");
        assertThat(html).doesNotContain("@fixdesk.test");
    }

    @Test
    void theFiltersThatWereUsedAreShownAgainInTheForm() throws Exception {
        AuditSearchForm form = form();
        form.setActor("2");
        form.setAction("LOGIN_FAILED");
        form.setEntityType("USER");
        form.setEntityId("2");
        form.setFrom("2026-12-01");
        form.setTo("2026-12-07");
        form.setSize("100");
        form.setSecurity("1");
        searchReturns(searchView(form, List.of(), false));

        String html = searchPage(get("/audit"));

        assertThat(element(html, "audit-actor", "select"))
                .contains("<option value=\"2\" selected=\"selected\">Farid Rahman (TECHNICIAN, #2)</option>");
        assertThat(count(element(html, "audit-actor", "select"), "selected=\"selected\"")).isEqualTo(1);
        assertThat(element(html, "audit-action", "select"))
                .contains("<option value=\"LOGIN_FAILED\" selected=\"selected\">LOGIN_FAILED</option>");
        assertThat(element(html, "audit-entity-type", "select"))
                .contains("<option value=\"USER\" selected=\"selected\">USER</option>");
        assertThat(tagWith(html, "name=\"entityId\"")).contains("value=\"2\"");
        assertThat(tagWith(html, "name=\"from\"")).contains("value=\"2026-12-01\"");
        assertThat(tagWith(html, "name=\"to\"")).contains("value=\"2026-12-07\"");
        assertThat(element(html, "audit-size", "select"))
                .contains("<option value=\"100\" selected=\"selected\">100</option>");
        assertThat(tagWith(html, "name=\"security\"")).contains("checked");
    }

    @Test
    void theSystemActorAndAChoiceThatIsNotOnTheListStaySelected() throws Exception {
        AuditSearchForm system = form();
        system.setActor("system");
        searchReturns(searchView(system, List.of(), false));
        assertThat(element(searchPage(get("/audit")), "audit-actor", "select"))
                .contains("<option value=\"system\" selected=\"selected\">System / no actor</option>");

        // A user beyond the listed ones and an action that has no row: still shown, so the search can be repeated.
        AuditSearchForm unlisted = form();
        unlisted.setActor("99");
        unlisted.setAction("NEVER_WRITTEN");
        searchReturns(searchView(unlisted, List.of(), false));
        String html = searchPage(get("/audit"));
        assertThat(element(html, "audit-actor", "select"))
                .contains("<option value=\"99\" selected=\"selected\">User #99</option>");
        assertThat(element(html, "audit-action", "select"))
                .contains("<option value=\"NEVER_WRITTEN\" selected=\"selected\">NEVER_WRITTEN</option>");
    }

    @Test
    void theRowsShowTimeActorActionEntityDetailAndAddress() throws Exception {
        searchReturns(searchView(form(), List.of(login(), assessed(), refused()), false));

        String html = searchPage(get("/audit"));

        String table = element(html, "audit-table", "table");
        assertThat(tagWith(html, "id=\"audit-table\"")).contains("class=\"table table-sm table-hover\"");
        for (String heading : List.of("Time", "Actor", "Action", "Entity", "Detail", "IP")) {
            assertThat(table).contains("<th scope=\"col\">" + heading + "</th>");
        }
        assertThat(count(table, "<tr>")).isEqualTo(4);
        // To the second.
        assertThat(table).contains(">2026-12-08 09:15:30</td>").contains(">2026-12-08 09:10:30</td>")
                .contains(">Farid Rahman</span>").contains(">TECHNICIAN</span>")
                .contains("<td>LOGIN_SUCCESS</td>").contains(">USER #2</span>")
                .contains("<td class=\"text-nowrap\">127.0.0.1</td>")
                .contains("<td class=\"text-break\">priority=CRITICAL score=95 source=RULES</td>")
                .contains("<td class=\"text-break\">GET /audit</td>").contains(">10.0.0.7</td>");
        assertThat(html).doesNotContain(EMPTY).doesNotContain("id=\"audit-empty\"")
                .doesNotContain("id=\"audit-filter-errors\"");
    }

    @Test
    void aRowWithoutAnActorIsShownAsTheSystem() throws Exception {
        searchReturns(searchView(form(), List.of(assessed()), false));

        String table = element(searchPage(get("/audit")), "audit-table", "table");

        assertThat(table).contains("<span class=\"text-body-secondary\">System</span>");
        // No role badge and no empty name next to it.
        assertThat(table).doesNotContain("text-bg-secondary").doesNotContain("User #");
    }

    @Test
    void aTicketRowLinksToTheAuditHistoryOfThatTicketAndNoOtherRowIsALink() throws Exception {
        searchReturns(searchView(form(), List.of(login(), assessed(), refused()), false));

        String table = element(searchPage(get("/audit")), "audit-table", "table");

        assertThat(table).contains("<a href=\"/audit/tickets/7\">TICKET #7</a>");
        assertThat(count(table, "<a ")).isEqualTo(1);
        // A user row names its entity as text; a row without an entity shows none.
        assertThat(table).contains(">USER #2</span>").doesNotContain("href=\"/audit/tickets/2\"")
                .doesNotContain("null");
    }

    @Test
    void aTicketRowWithoutAnIdIsNotALink() throws Exception {
        searchReturns(searchView(form(), List.of(new AuditRow(40, AT, 1L, "Noraini Hassan", "ADMIN",
                "TICKET_ACCESS_DENIED", "TICKET", null, "read", IP)), false));

        String table = element(searchPage(get("/audit")), "audit-table", "table");

        assertThat(table).contains(">TICKET</span>").doesNotContain("<a ").doesNotContain("/audit/tickets/");
    }

    @Test
    void markupInADetailIsShownAsText() throws Exception {
        searchReturns(searchView(form(), List.of(new AuditRow(41, AT, null, null, null, "LOGIN_FAILED", null, null,
                SCRIPT, IP)), false));

        String html = searchPage(get("/audit"));

        nothingRuns(html);
        assertThat(html).contains("<td class=\"text-break\">" + ESCAPED_SCRIPT + "</td>");
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(1);
    }

    @Test
    void markupInANameARoleAnActionAnEntityOrAnAddressIsShownAsText() throws Exception {
        searchReturns(new AuditSearchView(AuditFilter.parse(form(), TODAY),
                List.of(new AuditRow(42, AT, 9L, SCRIPT, IMG, SCRIPT, IMG, 5L, IMG, SCRIPT)), false,
                List.of(new ActorOption(9, SCRIPT, IMG)), List.of(SCRIPT), AuditFilter.ENTITY_TYPES));

        String html = searchPage(get("/audit"));

        nothingRuns(html);
        // In the table: the name, the action and the address. In the filters: the actor and the action (twice).
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(6);
        // In the table: the role, the entity and the detail. In the filters: the role of the actor.
        assertThat(count(html, ESCAPED_IMG)).isEqualTo(4);
        assertThat(html).contains("<option value=\"9\">" + ESCAPED_SCRIPT + " (" + ESCAPED_IMG + ", #9)</option>")
                .contains("<option value=\"" + ESCAPED_SCRIPT + "\">" + ESCAPED_SCRIPT + "</option>");
    }

    @Test
    void withoutRowsThePageSaysSoAndShowsNoTable() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        String html = searchPage(get("/audit"));

        assertThat(html).contains(EMPTY).doesNotContain("id=\"audit-table\"");
        assertThat(tagWith(html, "id=\"audit-empty\"")).startsWith("<p");
        // The filters stay, so the search can be changed.
        assertThat(html).contains("id=\"audit-filter\"").contains("id=\"audit-paging\"");
    }

    @Test
    void aFilterThatWasNotValidShowsItsFixedMessageAndNeverTheValue() throws Exception {
        AuditSearchForm broken = form();
        broken.setSize("999");
        broken.setAction(SCRIPT);
        broken.setFrom("2026-12-08");
        broken.setTo("2026-12-07");
        searchReturns(searchView(broken, List.of(login()), false));

        String html = searchPage(get("/audit").param("size", "999").param("action", SCRIPT)
                .param("from", "2026-12-08").param("to", "2026-12-07"));

        String errors = element(html, "audit-filter-errors", "div");
        assertThat(tagWith(html, "id=\"audit-filter-errors\"")).contains("class=\"alert alert-warning\"");
        assertThat(errors).contains("<li>" + AuditFilter.ACTION_INVALID + "</li>")
                .contains("<li>" + AuditFilter.DATES_INVALID + "</li>")
                .contains("<li>" + AuditFilter.SIZE_INVALID + "</li>");
        assertThat(count(errors, "<li>")).isEqualTo(3);
        // What was typed is not on the page in any form: the form shows the defaults that were used.
        nothingRuns(html);
        assertThat(html).doesNotContain(ESCAPED_SCRIPT).doesNotContain("999");
        assertThat(element(html, "audit-size", "select"))
                .contains("<option value=\"50\" selected=\"selected\">50</option>");
        assertThat(tagWith(html, "name=\"from\"")).contains("value=\"2026-11-09\"");
        assertThat(tagWith(html, "name=\"to\"")).contains("value=\"2026-12-08\"");
    }

    // ---- paging ----

    @Test
    void theFirstPageWithoutMoreRowsHasNoLinkToAnotherPage() throws Exception {
        searchReturns(searchView(form(), List.of(login()), false));

        String paging = element(searchPage(get("/audit")), "audit-paging", "nav");

        assertThat(paging).contains(">Page 1</span>").doesNotContain("Newer").doesNotContain("Older")
                .doesNotContain("<a ");
    }

    @Test
    void theFirstPageWithMoreRowsLinksToTheOlderPageOnly() throws Exception {
        searchReturns(searchView(form(), List.of(login()), true));

        String html = searchPage(get("/audit"));

        String paging = element(html, "audit-paging", "nav");
        assertThat(paging).contains(">Older</a>").doesNotContain("Newer");
        assertThat(hrefOf(html, "audit-older")).isEqualTo("/audit?actor=&action=&entityType=&entityId="
                + "&from=2026-11-09&to=2026-12-08&size=50&security=&page=2");
    }

    @Test
    void aMiddlePageLinksBothWaysAndCarriesEveryFilterThatWasUsed() throws Exception {
        AuditSearchForm form = form();
        form.setActor("2");
        form.setAction("LOGIN_FAILED");
        form.setEntityType("USER");
        form.setEntityId("2");
        form.setFrom("2026-12-01");
        form.setTo("2026-12-07");
        form.setPage("3");
        form.setSize("25");
        form.setSecurity("1");
        searchReturns(searchView(form, List.of(login()), true));

        String html = searchPage(get("/audit"));

        String filters = "/audit?actor=2&action=LOGIN_FAILED&entityType=USER&entityId=2"
                + "&from=2026-12-01&to=2026-12-07&size=25&security=1&page=";
        assertThat(hrefOf(html, "audit-newer")).isEqualTo(filters + "2");
        assertThat(hrefOf(html, "audit-older")).isEqualTo(filters + "4");
        String paging = element(html, "audit-paging", "nav");
        assertThat(paging).contains(">Newer</a>").contains(">Page 3</span>").contains(">Older</a>");
        // Newer first, then the page, then older.
        assertThat(paging.indexOf("Newer")).isLessThan(paging.indexOf("Page 3"));
        assertThat(paging.indexOf("Page 3")).isLessThan(paging.indexOf("Older"));
    }

    @Test
    void theSystemActorIsCarriedByThePagingLinks() throws Exception {
        AuditSearchForm form = form();
        form.setActor("system");
        form.setPage("2");
        searchReturns(searchView(form, List.of(assessed()), false));

        String html = searchPage(get("/audit"));

        assertThat(hrefOf(html, "audit-newer")).startsWith("/audit?actor=system&action=&").endsWith("&page=1");
        assertThat(element(html, "audit-paging", "nav")).doesNotContain("Older");
    }

    @Test
    void theLastAllowedPageHasNoOlderLinkEvenWhenRowsFollow() throws Exception {
        AuditSearchForm form = form();
        form.setPage("500");
        searchReturns(searchView(form, List.of(login()), true));

        String html = searchPage(get("/audit"));

        assertThat(element(html, "audit-paging", "nav")).contains(">Page 500</span>").contains("Newer")
                .doesNotContain("Older");
        assertThat(hrefOf(html, "audit-newer")).endsWith("&page=499");
    }

    // ---- the history of one ticket ----

    @Test
    void theHeaderShowsTheTicketAndLinksToItsStatusTimeline() throws Exception {
        when(auditQueryService.ticketHistory(ADMIN, 7, IP)).thenReturn(emptyHistory());

        String html = ticketPage(7);

        String header = element(html, "audit-ticket-header", "section");
        assertThat(header).contains(">#7</span>").contains(">Someone is stuck in the Block A escalator</span>")
                .contains(">OPEN</span>").contains(">CRITICAL</span>").contains("Reported 2026-12-08 09:15:30")
                .contains("href=\"/tickets/7\"").contains(">Status timeline on the ticket page</a>");
        // Back to the search, above and below the lists.
        assertThat(count(html, "<a href=\"/audit\">Back to the audit log</a>")).isEqualTo(2);
    }

    @Test
    void aTicketWithoutHistoryShowsTheFourEmptyStatesAndNoTable() throws Exception {
        when(auditQueryService.ticketHistory(ADMIN, 7, IP)).thenReturn(emptyHistory());

        String html = ticketPage(7);

        assertThat(element(html, "audit-ticket-audit-empty", "p"))
                .contains("No audit entries are recorded for this ticket.");
        assertThat(element(html, "audit-ticket-decisions-empty", "p"))
                .contains("This ticket has not been assessed yet.");
        assertThat(element(html, "audit-ticket-escalations-empty", "p"))
                .contains("No escalation was started for this ticket.");
        assertThat(element(html, "audit-ticket-ai-actions-empty", "p"))
                .contains("No AI actions were proposed for this ticket.");
        assertThat(html).doesNotContain("<table").doesNotContain("id=\"audit-ticket-audit\"")
                .doesNotContain("id=\"audit-ticket-decisions\"").doesNotContain("id=\"audit-ticket-escalations\"")
                .doesNotContain("id=\"audit-ticket-ai-actions\"");
    }

    @Test
    void theFourListsOfATicketAreShownAsTablesWithoutTheirEmptyStates() throws Exception {
        when(auditQueryService.ticketHistory(ADMIN, 7, IP)).thenReturn(new TicketHistoryView(ticket(),
                List.of(assessed(), new AuditRow(33, AT, 2L, "Farid Rahman", "TECHNICIAN", "TICKET_STARTED", "TICKET",
                        7L, "status: OPEN to IN_PROGRESS", IP)),
                List.of(new DecisionRow(AT.minusMinutes(5), "CRITICAL", 95, "Someone is in danger now", "RULES", null,
                                true, false),
                        new DecisionRow(AT, "HIGH", 75, "Checked on site", "ADMIN", null, null, null)),
                List.of(new EscalationRow(4, "LIFE_SAFETY", 1, "IN_APP", "Farid Rahman", AT.minusMinutes(5),
                                AT.minusMinutes(2), "Farid Rahman"),
                        new EscalationRow(5, "LIFE_SAFETY", 2, "EMAIL", null, AT, null, null)),
                List.of(new AiActionRow(6, "ASSIGN", "EXECUTED", "WEB", AT.minusMinutes(4), AT.plusMinutes(6),
                                AT.minusMinutes(3), AT.minusMinutes(3), "Noraini Hassan"),
                        new AiActionRow(7, "ADD_NOTE", "PENDING", null, AT, AT.plusMinutes(10), null, null, null))));

        String html = ticketPage(7);

        String audit = element(html, "audit-ticket-audit", "table");
        assertThat(audit).contains(">2026-12-08 09:10:30</td>").contains(">System</span>")
                .contains("<td>TICKET_ASSESSED</td>").contains(">priority=CRITICAL score=95 source=RULES</td>")
                .contains(">Farid Rahman</span>").contains("<td>TICKET_STARTED</td>").contains(">127.0.0.1</td>");
        // The rows of this page are all about this ticket: none links to itself.
        assertThat(audit).doesNotContain("<a ");

        String decisions = element(html, "audit-ticket-decisions", "table");
        assertThat(decisions).contains("<td>CRITICAL</td>").contains("<td>95</td>").contains("<td>RULES</td>")
                .contains("<td>Yes</td>").contains("<td>No</td>").contains(">Someone is in danger now</td>")
                .contains("<td>HIGH</td>").contains("<td>75</td>").contains("<td>ADMIN</td>")
                .contains("<td>Not known</td>").contains(">Checked on site</td>").contains("<td>None</td>");
        // Oldest first: the rules, then the admin.
        assertThat(decisions.indexOf("RULES")).isLessThan(decisions.indexOf("ADMIN"));

        String escalations = element(html, "audit-ticket-escalations", "table");
        assertThat(escalations).contains("<td>LIFE_SAFETY</td>").contains("<td>IN_APP</td>")
                .contains("<td>Farid Rahman</td>").contains(">2026-12-08 09:13:30</span>")
                .contains(">by Farid Rahman</span>").contains("<td>EMAIL</td>")
                .contains("<td>Nobody in particular</td>").contains(">Not yet</span>");

        String actions = element(html, "audit-ticket-ai-actions", "table");
        assertThat(actions).contains("<td>ASSIGN</td>").contains("<td>EXECUTED</td>").contains("<td>WEB</td>")
                .contains("<td>Noraini Hassan</td>").contains("<td>ADD_NOTE</td>").contains("<td>PENDING</td>")
                .contains(">Not yet</td>").contains("<td>Nobody yet</td>");

        assertThat(html).doesNotContain("-empty\"");
        assertThat(count(html, "<table")).isEqualTo(4);
    }

    @Test
    void markupInTheTitleTheDetailsTheReasonsAndTheNamesOfATicketIsShownAsText() throws Exception {
        when(auditQueryService.ticketHistory(ADMIN, 7, IP)).thenReturn(new TicketHistoryView(
                new TicketHeader(7, SCRIPT, IMG, IMG, AT),
                List.of(new AuditRow(33, AT, 2L, SCRIPT, IMG, SCRIPT, "TICKET", 7L, SCRIPT, IMG)),
                List.of(new DecisionRow(AT, IMG, 95, SCRIPT, IMG, SCRIPT, true, false)),
                List.of(new EscalationRow(4, IMG, 1, IMG, SCRIPT, AT, AT, SCRIPT)),
                List.of(new AiActionRow(6, IMG, IMG, IMG, AT, AT, AT, AT, SCRIPT))));

        String html = ticketPage(7);

        nothingRuns(html);
        // The title; the name, the action and the detail of the audit row; the reason and the model of the
        // decision; the two names of the escalation; the name on the proposed action.
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(9);
        // Status and priority; the role and the address; priority and source; level and channel; three of the action.
        assertThat(count(html, ESCAPED_IMG)).isEqualTo(11);
    }

    @Test
    void thePagesLoadNothingFromAnotherSite() throws Exception {
        searchReturns(searchView(form(), List.of(login(), assessed()), true));
        when(auditQueryService.ticketHistory(ADMIN, 7, IP)).thenReturn(emptyHistory());

        for (String html : List.of(searchPage(get("/audit")), ticketPage(7))) {
            assertThat(html).doesNotContain("http://").doesNotContain("https://").doesNotContain("src=\"//");
        }
    }

    @Test
    void theMenuOfAnAdminLinksToTheAuditLog() throws Exception {
        searchReturns(searchView(form(), List.of(), false));

        assertThat(searchPage(get("/audit"))).contains("<a class=\"nav-link\" href=\"/audit\">Audit Log</a>");
        verify(auditQueryService, never()).ticketHistory(any(), anyLong(), anyString());
    }
}
