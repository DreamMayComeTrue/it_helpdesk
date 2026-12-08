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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Category;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Both knowledge-base controllers with their real templates and a mocked service.
 * Everything a person typed (a title, an article text, a search, a name) comes out
 * as text on every page: markup in it is shown, never run.
 */
@WebMvcTest(controllers = {KbController.class, KbManageController.class})
class KbRenderingTest {

    private static final String IP = "127.0.0.1";
    private static final String SCRIPT = "<script>alert(1)</script>";
    private static final String ESCAPED_SCRIPT = "&lt;script&gt;alert(1)&lt;/script&gt;";
    private static final String IMG = "<img src=x onerror=alert(1)>";
    private static final String ESCAPED_IMG = "&lt;img src=x onerror=alert(1)&gt;";
    /** Text that would close an attribute and open a new one. */
    private static final String BREAKOUT = "\" autofocus onfocus=\"alert(1)";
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

    private String page(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    /** No tag that could run something, and no attribute that could, came out of user text. */
    private static void nothingRuns(String html) {
        assertThat(html).doesNotContain(SCRIPT).doesNotContain(IMG).doesNotContain("<img")
                .doesNotContain("onerror=alert(1)>").doesNotContain(" onfocus=\"alert(1)");
        // The one script of the page is the local Bootstrap bundle of the layout.
        assertThat(count(html, "<script")).isEqualTo(1);
        assertThat(html).contains("<script src=\"/vendor/bootstrap/js/bootstrap.bundle.min.js\"></script>");
    }

    // ---- the search page ----

    @Test
    void aSearchForMarkupIsShownAsTextInTheHeadingAndInTheBox() throws Exception {
        when(kbService.search(USER, SCRIPT)).thenReturn(new KbSearchView(SCRIPT, List.of(), true));

        String html = page(get("/kb").session(session(USER)).param("q", SCRIPT));

        nothingRuns(html);
        // Once in the search box, once in "Results for".
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(2);
        assertThat(html).contains("value=\"" + ESCAPED_SCRIPT + "\"");
    }

    @Test
    void aSearchCannotBreakOutOfTheValueAttributeOfTheBox() throws Exception {
        when(kbService.search(USER, BREAKOUT)).thenReturn(new KbSearchView(BREAKOUT, List.of(), true));

        String html = page(get("/kb").session(session(USER)).param("q", BREAKOUT));

        nothingRuns(html);
        assertThat(html).contains("value=\"&quot; autofocus onfocus=&quot;alert(1)\"")
                .doesNotContain("value=\"\" autofocus");
    }

    @Test
    void titlesSnippetsAndCategoryNamesOfResultsAreShownAsText() throws Exception {
        when(kbService.search(USER, "wifi")).thenReturn(new KbSearchView("wifi",
                List.of(new KbSearchResult(1, SCRIPT, IMG + "\nsecond line", SCRIPT, 3)), true));

        String html = page(get("/kb").session(session(USER)).param("q", "wifi"));

        nothingRuns(html);
        // The title and the category.
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(2);
        assertThat(html).contains(ESCAPED_IMG + "\nsecond line").contains("href=\"/kb/1\"");
    }

    // ---- the article page ----

    @Test
    void theTitleTheTextTheCategoryAndTheAuthorOfAnArticleAreShownAsText() throws Exception {
        when(kbService.read(USER, 4)).thenReturn(new KbArticle(4, SCRIPT, "Line one\n" + SCRIPT + "\n" + IMG, 6, IMG,
                1, SCRIPT, true, 2, WRITTEN, null));

        String html = page(get("/kb/4").session(session(USER)));

        nothingRuns(html);
        // The page title, the heading, the author and the text.
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(4);
        // The category and the text.
        assertThat(count(html, ESCAPED_IMG)).isEqualTo(2);
        assertThat(html).contains("<title>" + ESCAPED_SCRIPT + " · FixDesk</title>")
                .contains(">Line one\n" + ESCAPED_SCRIPT + "\n" + ESCAPED_IMG + "</div>");
    }

    @Test
    void lineBreaksOfAnArticleStayLineBreaksAndNeverBecomeTags() throws Exception {
        when(kbService.read(USER, 4)).thenReturn(new KbArticle(4, "Print from your laptop",
                "1. Connect to the faculty Wi-Fi.\n2. Add the printer.\n\n3. Print a test page.", 6, "Printer", 1,
                "Noraini Hassan", true, 2, WRITTEN, null));

        String html = page(get("/kb/4").session(session(USER)));

        assertThat(html).contains("style=\"white-space: pre-wrap\"")
                .contains(">1. Connect to the faculty Wi-Fi.\n2. Add the printer.\n\n3. Print a test page.</div>")
                .doesNotContain("<br");
    }

    // ---- the manage pages ----

    @Test
    void titlesCategoriesAndAuthorsOnTheManageListAreShownAsText() throws Exception {
        when(kbService.manageList(eq(ADMIN), any())).thenReturn(List.of(
                new KbManageRow(6, SCRIPT, IMG, SCRIPT, 20, false, 0, WRITTEN)));

        String html = page(get("/kb/manage").session(session(ADMIN)));

        nothingRuns(html);
        assertThat(count(html, ESCAPED_SCRIPT)).isEqualTo(2);
        assertThat(count(html, ESCAPED_IMG)).isEqualTo(1);
        assertThat(html).contains("action=\"/kb/manage/6/publish\"");
    }

    @Test
    void aStoredArticleWithMarkupIsShownAsTextInTheEditForm() throws Exception {
        KbArticleForm stored = new KbArticleForm();
        stored.setTitle(BREAKOUT + SCRIPT);
        stored.setCategoryId(3L);
        stored.setBody("</textarea>" + SCRIPT);
        when(kbService.editForm(TECH, 6, IP)).thenReturn(stored);
        when(kbService.categories()).thenReturn(List.of(new Category(3, IMG)));

        String html = page(get("/kb/manage/6/edit").session(session(TECH)));

        nothingRuns(html);
        // The text cannot close the textarea, the title cannot close its attribute, a category name is text.
        assertThat(html).contains("&lt;/textarea&gt;" + ESCAPED_SCRIPT + "</textarea>")
                .contains("value=\"&quot; autofocus onfocus=&quot;alert(1)" + ESCAPED_SCRIPT + "\"")
                .contains(">" + ESCAPED_IMG + "</option>");
        assertThat(count(html, "</textarea>")).isEqualTo(1);
    }

    @Test
    void aRefusedFormEchoesWhatWasTypedAsText() throws Exception {
        when(kbService.categories()).thenReturn(List.of(new Category(3, "Lab PC")));

        // Too short a text (11 characters), so the form comes back with what was typed in it.
        String html = page(post("/kb/manage/new").session(session(TECH)).param("_csrf", TOKEN)
                .param("title", SCRIPT).param("categoryId", "3").param("body", "<img src=x>"));

        nothingRuns(html);
        assertThat(html).contains("value=\"" + ESCAPED_SCRIPT + "\"").contains("&lt;img src=x&gt;</textarea>")
                .contains("The article text must be 20 to 10000 characters.")
                .contains("<option value=\"3\" selected=\"selected\">Lab PC</option>");
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void aTamperedCategoryIsNeverEchoedIntoThePage() throws Exception {
        when(kbService.categories()).thenReturn(List.of(new Category(3, "Lab PC")));

        String html = page(post("/kb/manage/new").session(session(TECH)).param("_csrf", TOKEN)
                .param("title", "Lab PC will not start").param("categoryId", SCRIPT)
                .param("body", "Check that the power cable is pushed in."));

        nothingRuns(html);
        assertThat(html).doesNotContain(ESCAPED_SCRIPT).contains("Choose a category.");
    }

    // ---- both controllers together ----

    @Test
    void theManagePagesAndTheArticlePageDoNotTakeEachOthersUrls() throws Exception {
        when(kbService.manageList(eq(TECH), any())).thenReturn(List.of());
        when(kbService.categories()).thenReturn(List.of(new Category(3, "Lab PC")));

        // "manage" and "new" are never read as an article id.
        assertThat(page(get("/kb/manage").session(session(TECH)))).contains("Manage Articles");
        assertThat(page(get("/kb/manage/new").session(session(TECH)))).contains("New article");

        verify(kbService, never()).read(any(), anyLong());
    }

    @Test
    void everyRoleSeesTheLayoutAroundTheSearchPage() throws Exception {
        for (SessionUser who : List.of(USER, TECH, ADMIN)) {
            when(kbService.search(who, null)).thenReturn(new KbSearchView("", List.of(), false));

            String html = page(get("/kb").session(session(who)));

            assertThat(html).contains("href=\"/kb\"").contains("Knowledge Base").contains("Log out");
            // The link to the manage pages is in the menu of staff only.
            assertThat(html.contains("href=\"/kb/manage\"")).isEqualTo(who.isStaff());
        }
    }
}
