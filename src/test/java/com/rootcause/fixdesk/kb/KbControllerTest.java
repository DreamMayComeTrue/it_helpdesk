package com.rootcause.fixdesk.kb;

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
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The search page and the article page through MockMvc: real interceptors and templates, mocked KbService. */
@WebMvcTest(controllers = KbController.class)
class KbControllerTest {

    private static final String NO_MATCH = "No articles match your search.";
    private static final String REPORT_LINK = "href=\"/tickets/new\"";
    private static final LocalDateTime WRITTEN = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KbService kbService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValid() {
        stubActive(userService, USER, TECH, ADMIN);
    }

    // ---- fixtures ----

    private static KbSearchResult wifi() {
        return new KbSearchResult(1, "Connect to the faculty Wi-Fi", "Turn on Wi-Fi and choose the faculty network.",
                "Network", 12);
    }

    private static KbSearchResult printer() {
        return new KbSearchResult(4, "Print from your laptop", "Connect your laptop to the faculty Wi-Fi first.",
                "Printer", 1);
    }

    private static KbArticle article(boolean published, LocalDateTime updatedAt) {
        return new KbArticle(4, "Print from your laptop", "Connect your laptop first.\nThen add the printer.", 6,
                "Printer", 1, "Noraini Hassan", published, 8, WRITTEN, updatedAt);
    }

    private String searchPage(SessionUser who, String query) throws Exception {
        var request = get("/kb").session(session(who));
        if (query != null) {
            request = request.param("q", query);
        }
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(view().name("kb/search"))
                .andReturn().getResponse().getContentAsString();
    }

    private String articlePage(SessionUser who, long id) throws Exception {
        return mvc.perform(get("/kb/" + id).session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/article"))
                .andReturn().getResponse().getContentAsString();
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

    // ---- the search page ----

    @Test
    void withoutAQueryThePageListsTheMostViewedArticles() throws Exception {
        when(kbService.search(eq(USER), isNull())).thenReturn(new KbSearchView("", List.of(wifi(), printer()), false));

        String html = searchPage(USER, null);

        assertThat(html).contains("<h1 class=\"h3 mb-3\">Knowledge Base</h1>").contains("Most viewed articles")
                .contains("<a class=\"fw-semibold\" href=\"/kb/1\">Connect to the faculty Wi-Fi</a>")
                .contains("<a class=\"fw-semibold\" href=\"/kb/4\">Print from your laptop</a>")
                .contains(">Network</span>").contains(">Printer</span>")
                .contains("Turn on Wi-Fi and choose the faculty network.")
                .contains("12 views").contains("1 view<")
                .doesNotContain("Results for").doesNotContain(NO_MATCH).doesNotContain("id=\"kb-empty\"");
        verify(kbService).search(USER, null);
    }

    @Test
    void theSearchFormIsAGetWithTheQueryBoxAndNoToken() throws Exception {
        when(kbService.search(eq(USER), isNull())).thenReturn(new KbSearchView("", List.of(wifi()), false));

        String html = searchPage(USER, null);

        String form = tagWith(html, "id=\"kb-search-form\"");
        assertThat(form).contains("action=\"/kb\"").contains("method=\"get\"");
        String box = tagWith(html, "name=\"q\"");
        assertThat(box).contains("type=\"search\"").contains("maxlength=\"100\"").contains("value=\"\"");
        // The one token on the page belongs to the log-out form of the layout.
        assertThat(count(html, "name=\"_csrf\"")).isEqualTo(1);
        assertThat(count(html, "method=\"post\"")).isEqualTo(1);
    }

    @Test
    void theQueryGoesToTheServiceAsItArrivedAndIsShownAgainInTheBox() throws Exception {
        when(kbService.search(USER, "  printer ")).thenReturn(new KbSearchView("printer", List.of(printer()), true));

        String html = searchPage(USER, "  printer ");

        // The controller does not trim, cut or clean: that is the service's work.
        verify(kbService).search(USER, "  printer ");
        assertThat(tagWith(html, "name=\"q\"")).contains("value=\"printer\"");
        assertThat(html).contains("Results for").contains("<span class=\"fw-semibold\">printer</span>")
                .contains("href=\"/kb/4\"").doesNotContain("Most viewed articles").doesNotContain(NO_MATCH);
    }

    @Test
    void anEmptyQueryIsNotAnError() throws Exception {
        when(kbService.search(USER, "")).thenReturn(new KbSearchView("", List.of(wifi()), false));
        when(kbService.search(USER, "   ")).thenReturn(new KbSearchView("", List.of(wifi()), false));

        assertThat(searchPage(USER, "")).contains("Most viewed articles");
        assertThat(searchPage(USER, "   ")).contains("Most viewed articles");
    }

    @Test
    void aQueryFullOfOperatorsIsAnOrdinaryPage() throws Exception {
        String typed = "+\"printer\" -lab* @x";
        when(kbService.search(USER, typed)).thenReturn(new KbSearchView(typed, List.of(printer()), true));

        String html = searchPage(USER, typed);

        assertThat(html).contains("href=\"/kb/4\"").contains("+&quot;printer&quot; -lab* @x");
    }

    @Test
    void noMatchShowsTheSentenceAndTheReportLinkToAUser() throws Exception {
        when(kbService.search(USER, "zzzz")).thenReturn(new KbSearchView("zzzz", List.of(), true));

        String html = searchPage(USER, "zzzz");

        assertThat(html).contains(NO_MATCH).contains("id=\"kb-report-link\"").contains(">Report a problem</a>")
                .doesNotContain("id=\"kb-results\"").doesNotContain("id=\"kb-empty\"");
        assertThat(tagWith(html, "id=\"kb-report-link\"")).contains(REPORT_LINK);
    }

    @Test
    void noMatchShowsTheSentenceWithoutTheReportLinkToStaff() throws Exception {
        for (SessionUser staff : List.of(TECH, ADMIN)) {
            when(kbService.search(staff, "zzzz")).thenReturn(new KbSearchView("zzzz", List.of(), true));

            String html = searchPage(staff, "zzzz");

            // Staff do not file tickets, and their menu has no link to the ticket form either.
            assertThat(html).contains(NO_MATCH).doesNotContain("id=\"kb-report-link\"")
                    .doesNotContain("Report a problem").doesNotContain(REPORT_LINK);
        }
    }

    @Test
    void aMatchNeverShowsTheNoMatchCard() throws Exception {
        when(kbService.search(USER, "wifi")).thenReturn(new KbSearchView("wifi", List.of(wifi()), true));

        String html = searchPage(USER, "wifi");

        assertThat(html).doesNotContain(NO_MATCH).doesNotContain("id=\"kb-report-link\"");
        // The menu of a user has its own link to the ticket form; the page adds none.
        assertThat(count(html, REPORT_LINK)).isEqualTo(1);
    }

    @Test
    void withNoPublishedArticleAndNoQueryThePageSaysSo() throws Exception {
        when(kbService.search(eq(USER), isNull())).thenReturn(new KbSearchView("", List.of(), false));

        String html = searchPage(USER, null);

        assertThat(html).contains("There are no published articles yet.").doesNotContain(NO_MATCH)
                .doesNotContain("Most viewed articles").doesNotContain("id=\"kb-results\"")
                .doesNotContain("id=\"kb-report-link\"");
    }

    @Test
    void aLongSnippetEndsInThreeDots() throws Exception {
        String start = "word ".repeat(40);
        // The DAO hands over one character more than is shown: that is how a body that goes on is known.
        when(kbService.search(eq(USER), isNull())).thenReturn(new KbSearchView("",
                List.of(new KbSearchResult(2, "Projector shows no picture", start + "w", "Projector / AV", 0)),
                false));

        String html = searchPage(USER, null);

        assertThat(start).hasSize(KbSearchResult.SNIPPET_LENGTH);
        assertThat(html).contains(start.stripTrailing() + "...").doesNotContain(start + "w").contains("0 views");
    }

    @Test
    void aBodyThatEndsAtTheLengthOfASnippetIsShownWholeWithoutDots() throws Exception {
        String whole = "word ".repeat(39) + "word.";
        when(kbService.search(eq(USER), isNull())).thenReturn(new KbSearchView("",
                List.of(new KbSearchResult(2, "Projector shows no picture", whole, "Projector / AV", 0)), false));

        String html = searchPage(USER, null);

        assertThat(whole).hasSize(KbSearchResult.SNIPPET_LENGTH);
        assertThat(html).contains(whole + "</p>").doesNotContain("...");
    }

    @Test
    void everyRoleMaySearch() throws Exception {
        for (SessionUser who : List.of(USER, TECH, ADMIN)) {
            when(kbService.search(who, "wifi")).thenReturn(new KbSearchView("wifi", List.of(wifi()), true));

            assertThat(searchPage(who, "wifi")).contains("href=\"/kb/1\"");
        }
        verifyNoInteractions(auditService);
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/kb")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/kb").param("q", "wifi")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/kb/4")).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(kbService);
    }

    // ---- one article ----

    @Test
    void aPublishedArticleShowsItsTitleCategoryAuthorDatesViewsAndText() throws Exception {
        when(kbService.read(USER, 4)).thenReturn(article(true, WRITTEN.plusDays(1).plusHours(2)));

        String html = articlePage(USER, 4);

        assertThat(html).contains("<span>Print from your laptop</span>")
                .contains("<title>Print from your laptop · FixDesk</title>")
                .contains(">Printer</span>").contains("Written by <span>Noraini Hassan</span>")
                .contains("on 1 Dec 2026").contains("Last changed 2 Dec 2026, 11:00").contains("8 views")
                .contains("href=\"/kb\"")
                .doesNotContain("id=\"kb-draft\"").doesNotContain("id=\"kb-draft-note\"");
        verify(kbService).read(USER, 4);
    }

    @Test
    void theTextKeepsItsLineBreaksWithoutAnyMarkup() throws Exception {
        when(kbService.read(USER, 4)).thenReturn(article(true, null));

        String html = articlePage(USER, 4);

        String body = tagWith(html, "id=\"kb-body\"");
        assertThat(body).contains("white-space: pre-wrap");
        assertThat(html).contains(">Connect your laptop first.\nThen add the printer.</div>")
                .doesNotContain("<br").doesNotContain("Last changed");
    }

    @Test
    void aDraftIsMarkedForTheAuthorAndTheAdminWhoMaySeeIt() throws Exception {
        when(kbService.read(TECH, 4)).thenReturn(article(false, null));
        when(kbService.read(ADMIN, 4)).thenReturn(article(false, null));

        for (SessionUser who : List.of(TECH, ADMIN)) {
            String html = articlePage(who, 4);

            assertThat(html).contains("id=\"kb-draft\"").contains(">Draft</span>")
                    .contains("This article is a draft.");
        }
    }

    @Test
    void aDraftOrAnUnknownArticleIsThe404PageWithNothingOfTheArticleOnIt() throws Exception {
        // The service answers the same for a draft the viewer may not see and for an id that does not exist.
        when(kbService.read(USER, 6)).thenThrow(new NotFoundException("Article not found"));
        when(kbService.read(TECH, 6)).thenThrow(new NotFoundException("Article not found"));
        when(kbService.read(USER, 99)).thenThrow(new NotFoundException("Article not found"));

        mvc.perform(get("/kb/6").session(session(USER))).andExpect(status().isNotFound());
        mvc.perform(get("/kb/6").session(session(TECH))).andExpect(status().isNotFound());
        mvc.perform(get("/kb/99").session(session(USER))).andExpect(status().isNotFound());
    }

    @Test
    void anIdThatIsNotANumberIsABadRequest() throws Exception {
        mvc.perform(get("/kb/abc").session(session(USER))).andExpect(status().isBadRequest());
        mvc.perform(get("/kb/1 OR 1=1").session(session(USER))).andExpect(status().isBadRequest());

        verify(kbService, org.mockito.Mockito.never()).read(any(), anyLong());
    }

    @Test
    void readingAndSearchingAreGetsOnly() throws Exception {
        mvc.perform(post("/kb").session(session(USER)).param("_csrf", TOKEN).param("q", "wifi"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/kb/4").session(session(USER)).param("_csrf", TOKEN))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(kbService);
    }

    @Test
    void thePagesLoadNothingFromAnotherSite() throws Exception {
        when(kbService.search(USER, "wifi")).thenReturn(new KbSearchView("wifi", List.of(wifi()), true));
        when(kbService.read(USER, 4)).thenReturn(article(true, null));

        for (String html : List.of(searchPage(USER, "wifi"), articlePage(USER, 4))) {
            assertThat(html).doesNotContain("http://").doesNotContain("https://").doesNotContain("src=\"//");
        }
    }
}
