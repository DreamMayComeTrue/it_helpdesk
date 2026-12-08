package com.rootcause.fixdesk.kb;

import static com.rootcause.fixdesk.security.TestSessions.ADMIN;
import static com.rootcause.fixdesk.security.TestSessions.TECH;
import static com.rootcause.fixdesk.security.TestSessions.TOKEN;
import static com.rootcause.fixdesk.security.TestSessions.USER;
import static com.rootcause.fixdesk.security.TestSessions.session;
import static com.rootcause.fixdesk.security.TestSessions.stubActive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Category;
import com.rootcause.fixdesk.user.UserService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The manage pages through MockMvc: real interceptors and templates, mocked KbService. */
@WebMvcTest(controllers = KbManageController.class)
class KbManageControllerTest {

    private static final String IP = "127.0.0.1";
    private static final String TITLE = "Lab PC will not start";
    private static final String BODY = "Check that the power cable is pushed in.\nThen hold the power button.";
    private static final LocalDateTime CHANGED = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private KbService kbService;
    @MockitoBean
    private UserService userService;
    @MockitoBean
    private AuditService auditService;

    @BeforeEach
    void sessionsAreStillValidAndTheCategoriesAreOffered() {
        stubActive(userService, USER, TECH, ADMIN);
        when(kbService.categories()).thenReturn(List.of(new Category(3, "Lab PC"), new Category(1, "Network"),
                new Category(6, "Printer")));
    }

    // ---- fixtures ----

    private static KbManageRow draft() {
        return new KbManageRow(6, TITLE, "Lab PC", "Farid", TECH.id(), false, 0, CHANGED);
    }

    private static KbManageRow published() {
        return new KbManageRow(1, "Connect to the faculty Wi-Fi", "Network", "Noraini Hassan", ADMIN.id(), true, 12,
                CHANGED.plusHours(3));
    }

    private static KbArticleForm storedForm() {
        KbArticleForm form = new KbArticleForm();
        form.setTitle(TITLE);
        form.setCategoryId(3L);
        form.setBody(BODY);
        return form;
    }

    private static MockHttpServletRequestBuilder postAs(SessionUser who, String path) {
        return post(path).session(session(who)).param("_csrf", TOKEN);
    }

    private static MockHttpServletRequestBuilder validForm(SessionUser who, String path) {
        return postAs(who, path).param("title", TITLE).param("categoryId", "3").param("body", BODY);
    }

    private String listPage(SessionUser who) throws Exception {
        return mvc.perform(get("/kb/manage").session(session(who)))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/manage"))
                .andReturn().getResponse().getContentAsString();
    }

    private static int count(String html, String part) {
        int found = 0;
        for (int at = html.indexOf(part); at >= 0; at = html.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    private KbArticleForm formSentToCreate(SessionUser who) {
        ArgumentCaptor<KbArticleForm> form = ArgumentCaptor.forClass(KbArticleForm.class);
        verify(kbService).create(eq(who), form.capture(), eq(IP));
        return form.getValue();
    }

    // ---- the list, per role ----

    @Test
    void anAdminSeesEveryArticleWithEditAndTheRightPublishOrUnpublishForm() throws Exception {
        when(kbService.manageList(ADMIN, IP)).thenReturn(List.of(draft(), published()));

        String html = listPage(ADMIN);

        assertThat(html).contains("<h1 class=\"h3 mb-0\">Manage Articles</h1>").contains("href=\"/kb/manage/new\"")
                .contains("<a href=\"/kb/6\">" + TITLE + "</a>").contains("<td>Lab PC</td>").contains("<td>Farid</td>")
                .contains(">Draft</span>").contains(">Published</span>").contains("<td>12</td>")
                .contains("1 Dec 2026, 09:00").contains("1 Dec 2026, 12:00")
                .contains("href=\"/kb/manage/6/edit\"").contains("href=\"/kb/manage/1/edit\"");
        // A draft can be published, a published article unpublished: never both, and each with the token.
        assertThat(html).contains("action=\"/kb/manage/6/publish\"").contains("action=\"/kb/manage/1/unpublish\"")
                .doesNotContain("action=\"/kb/manage/6/unpublish\"").doesNotContain("action=\"/kb/manage/1/publish\"");
        // The two forms of the table and the log-out form of the layout.
        assertThat(count(html, "method=\"post\"")).isEqualTo(3);
        assertThat(count(html, "name=\"_csrf\" value=\"" + TOKEN + "\"")).isEqualTo(3);
        assertThat(html).doesNotContain("Delete").doesNotContain("/delete");
    }

    @Test
    void aTechnicianSeesTheirArticlesWithEditAndTheStatusButNoPublishControl() throws Exception {
        when(kbService.manageList(TECH, IP)).thenReturn(List.of(draft(),
                new KbManageRow(2, "Projector shows no picture", "Projector / AV", "Farid", TECH.id(), true, 3,
                        CHANGED)));

        String html = listPage(TECH);

        assertThat(html).contains("Your articles, drafts first.").contains("href=\"/kb/manage/6/edit\"")
                .contains("href=\"/kb/manage/2/edit\"").contains(">Draft</span>").contains(">Published</span>")
                .contains("href=\"/kb/manage/new\"");
        assertThat(html).doesNotContain("/publish").doesNotContain("/unpublish").doesNotContain(">Publish</button>")
                .doesNotContain(">Unpublish</button>");
        // Only the log-out form of the layout.
        assertThat(count(html, "<form")).isEqualTo(1);
        // With the address of the request, for the audit row of a refusal.
        verify(kbService).manageList(TECH, IP);
    }

    @Test
    void anEmptyListSaysSoForEachRole() throws Exception {
        when(kbService.manageList(any(), eq(IP))).thenReturn(List.of());

        assertThat(listPage(TECH)).contains("You have not written an article yet.").doesNotContain("<table");
        assertThat(listPage(ADMIN)).contains("There are no articles yet.").doesNotContain("<table");
    }

    // ---- who may come here (RoleGuard, then the service) ----

    @Test
    void aUserGets403OnEveryManageRouteAndTheServiceIsNeverReached() throws Exception {
        mvc.perform(get("/kb/manage").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(get("/kb/manage/new").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(validForm(USER, "/kb/manage/new")).andExpect(status().isForbidden());
        mvc.perform(get("/kb/manage/6/edit").session(session(USER))).andExpect(status().isForbidden());
        mvc.perform(validForm(USER, "/kb/manage/6/edit")).andExpect(status().isForbidden());
        mvc.perform(postAs(USER, "/kb/manage/6/publish")).andExpect(status().isForbidden());
        mvc.perform(postAs(USER, "/kb/manage/6/unpublish")).andExpect(status().isForbidden());

        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("GET /kb/manage"),
                anyString());
        verify(auditService).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /kb/manage/new"),
                anyString());
        verify(auditService, times(7)).log(eq(USER.id()), eq("ACCESS_DENIED"), any(), any(), any(), anyString());
        verifyNoInteractions(kbService);
    }

    @Test
    void aTechnicianPostingToPublishOrUnpublishIsStoppedByRoleGuardAndAudited() throws Exception {
        mvc.perform(postAs(TECH, "/kb/manage/6/publish")).andExpect(status().isForbidden());
        mvc.perform(postAs(TECH, "/kb/manage/6/unpublish")).andExpect(status().isForbidden());

        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(), eq("POST /kb/manage/6/publish"),
                anyString());
        verify(auditService).log(eq(TECH.id()), eq("ACCESS_DENIED"), any(), any(),
                eq("POST /kb/manage/6/unpublish"), anyString());
        verifyNoInteractions(kbService);
    }

    @Test
    void theServiceRefusingIsThe403PageOnEveryRoute() throws Exception {
        // The second lock, behind RoleGuard.
        ForbiddenException refused = new ForbiddenException("No access to this article");
        when(kbService.manageList(TECH, IP)).thenThrow(refused);
        when(kbService.editForm(TECH, 6, IP)).thenThrow(refused);
        when(kbService.create(eq(TECH), any(), eq(IP))).thenThrow(refused);
        when(kbService.update(eq(TECH), eq(6L), any(), eq(IP))).thenThrow(refused);
        when(kbService.setPublished(eq(ADMIN), eq(6L), anyBoolean(), eq(IP))).thenThrow(refused);

        mvc.perform(get("/kb/manage").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(get("/kb/manage/6/edit").session(session(TECH))).andExpect(status().isForbidden());
        mvc.perform(validForm(TECH, "/kb/manage/new")).andExpect(status().isForbidden());
        mvc.perform(validForm(TECH, "/kb/manage/6/edit")).andExpect(status().isForbidden());
        mvc.perform(postAs(ADMIN, "/kb/manage/6/publish")).andExpect(status().isForbidden());
        mvc.perform(postAs(ADMIN, "/kb/manage/6/unpublish")).andExpect(status().isForbidden());
    }

    @Test
    void nobodyLoggedInIsSentToLogin() throws Exception {
        mvc.perform(get("/kb/manage")).andExpect(redirectedUrl("/login"));
        mvc.perform(post("/kb/manage/new").param("_csrf", TOKEN).param("title", TITLE))
                .andExpect(redirectedUrl("/login"));
        mvc.perform(post("/kb/manage/6/publish").param("_csrf", TOKEN)).andExpect(redirectedUrl("/login"));

        verifyNoInteractions(kbService);
    }

    // ---- CSRF ----

    @Test
    void everyPostWithoutTheCsrfTokenIsRefusedBeforeTheServiceIsReached() throws Exception {
        for (String path : List.of("/kb/manage/new", "/kb/manage/6/edit", "/kb/manage/6/publish",
                "/kb/manage/6/unpublish")) {
            mvc.perform(post(path).session(session(ADMIN)).param("title", TITLE).param("categoryId", "3")
                            .param("body", BODY))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path).session(session(ADMIN)).param("_csrf", "wrong-token").param("title", TITLE)
                            .param("categoryId", "3").param("body", BODY))
                    .andExpect(status().isForbidden());
        }

        verify(auditService, times(8)).log(eq(ADMIN.id()), eq("CSRF_REJECTED"), any(), any(), any(), anyString());
        verifyNoInteractions(kbService);
    }

    @Test
    void nothingIsChangedByAGet() throws Exception {
        mvc.perform(get("/kb/manage/6/publish").session(session(ADMIN))).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/kb/manage/6/unpublish").session(session(ADMIN))).andExpect(status().isMethodNotAllowed());

        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void thereIsNoRouteThatDeletesAnArticle() throws Exception {
        mvc.perform(postAs(ADMIN, "/kb/manage/6/delete")).andExpect(status().isNotFound());
        mvc.perform(post("/kb/6/delete").session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/kb/manage/6")
                        .session(session(ADMIN)).param("_csrf", TOKEN))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(403, 404, 405));

        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
        verify(kbService, never()).update(any(), anyLong(), any(), any());
    }

    // ---- create ----

    @Test
    void theNewFormStartsEmptyWithTheCategoriesAndTheToken() throws Exception {
        for (SessionUser staff : List.of(TECH, ADMIN)) {
            String html = mvc.perform(get("/kb/manage/new").session(session(staff)))
                    .andExpect(status().isOk())
                    .andExpect(view().name("kb/form"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(html).contains("<h1 class=\"h3 mb-3\">New article</h1>")
                    .contains("action=\"/kb/manage/new\"").contains("name=\"_csrf\" value=\"" + TOKEN + "\"")
                    .contains("name=\"title\"").contains("maxlength=\"150\"")
                    .contains("name=\"categoryId\"").contains("<option value=\"3\">Lab PC</option>")
                    .contains("<option value=\"1\">Network</option>")
                    .contains("name=\"body\"").contains("maxlength=\"10000\"")
                    .contains("Save as draft").contains("href=\"/kb/manage\"");
            // Nothing on the form offers the author, the published flag, the view count or an id.
            assertThat(html).doesNotContain("name=\"authorId\"").doesNotContain("name=\"published\"")
                    .doesNotContain("name=\"viewCount\"").doesNotContain("name=\"id\"")
                    .doesNotContain("type=\"hidden\" name=\"author");
        }
    }

    @Test
    void onlyATechnicianIsToldThatAnAdminPublishes() throws Exception {
        String tech = mvc.perform(get("/kb/manage/new").session(session(TECH))).andReturn().getResponse()
                .getContentAsString();
        String admin = mvc.perform(get("/kb/manage/new").session(session(ADMIN))).andReturn().getResponse()
                .getContentAsString();

        assertThat(tech).contains("id=\"kb-draft-rule\"").contains("An admin publishes articles.");
        assertThat(admin).doesNotContain("id=\"kb-draft-rule\"");
    }

    @Test
    void aValidArticleGoesToTheServiceTrimmedAndTheBrowserGoesBackToTheListWithTheDraftMessage() throws Exception {
        when(kbService.create(eq(TECH), any(), eq(IP))).thenReturn(7L);

        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "  " + TITLE + " ").param("categoryId", "3")
                        .param("body", "  First line of the text.\r\nSecond line.\r\n  "))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Article saved as a draft."))
                .andExpect(flash().attribute("error", nullValue()));

        KbArticleForm form = formSentToCreate(TECH);
        assertThat(form.getTitle()).isEqualTo(TITLE);
        assertThat(form.getCategoryId()).isEqualTo(3L);
        // A browser sends CR LF; the form counts and stores one LF per line break.
        assertThat(form.getBody()).isEqualTo("First line of the text.\nSecond line.");
    }

    @Test
    void anAdminsNewArticleIsADraftTooAndNoRouteOnCreatePublishes() throws Exception {
        when(kbService.create(eq(ADMIN), any(), eq(IP))).thenReturn(8L);

        mvc.perform(validForm(ADMIN, "/kb/manage/new"))
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Article saved as a draft."));

        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void extraPostedFieldsNeverReachTheService() throws Exception {
        when(kbService.create(eq(TECH), any(), eq(IP))).thenReturn(7L);

        // Somebody adds fields the form never offers: another author, published, a view count, an id.
        mvc.perform(validForm(TECH, "/kb/manage/new").param("authorId", "1").param("author_id", "1")
                        .param("published", "true").param("viewCount", "9999").param("view_count", "9999")
                        .param("id", "1").param("createdAt", "2020-01-01T00:00:00").param("class.module", "x"))
                .andExpect(redirectedUrl("/kb/manage"));

        // The service is called for the person logged in, with a form that has nowhere to carry the rest.
        KbArticleForm form = formSentToCreate(TECH);
        assertThat(form.getTitle()).isEqualTo(TITLE);
        assertThat(form.getCategoryId()).isEqualTo(3L);
        assertThat(form.getBody()).isEqualTo(BODY);
        assertThat(Arrays.stream(KbArticleForm.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers())).map(Field::getName))
                .containsExactlyInAnyOrder("title", "categoryId", "body");
        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void extraPostedFieldsOnAnEditDoNotChangeWhichArticleOrWhoseItIs() throws Exception {
        when(kbService.update(eq(TECH), eq(6L), any(), eq(IP))).thenReturn(true);

        mvc.perform(validForm(TECH, "/kb/manage/6/edit").param("id", "1").param("authorId", "1")
                        .param("published", "true").param("viewCount", "9999"))
                .andExpect(redirectedUrl("/kb/manage"));

        // The article of the URL, for the person of the session.
        verify(kbService).update(eq(TECH), eq(6L), any(KbArticleForm.class), eq(IP));
        verify(kbService, never()).update(any(), eq(1L), any(), any());
        verify(kbService, never()).setPublished(any(), anyLong(), anyBoolean(), any());
    }

    @Test
    void aBlankFormShowsOneMessagePerFieldNextToTheFieldAndSavesNothing() throws Exception {
        String html = mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "   ").param("categoryId", "")
                        .param("body", " \r\n "))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "categoryId", "body"))
                .andExpect(model().attributeErrorCount("form", 3))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<div class=\"invalid-feedback\">Enter a title.</div>")
                .contains("<div class=\"invalid-feedback\">Choose a category.</div>")
                .contains("<div class=\"invalid-feedback\">Write the article text.</div>")
                .doesNotContain("must be 5 to 150").doesNotContain("must be 20 to 10000")
                .contains("action=\"/kb/manage/new\"");
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void aTitleAndATextOfUnicodeSpacesOnlyAreMissingAndNotMerelyTooShort() throws Exception {
        // Five no-break spaces and twenty ideographic ones: long enough for the limits, but nothing to read.
        for (String path : List.of("/kb/manage/new", "/kb/manage/6/edit")) {
            String html = mvc.perform(postAs(TECH, path).param("title", "\u00A0".repeat(5)).param("categoryId", "3")
                            .param("body", "\u3000".repeat(20) + "\u200B\r\n"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("kb/form"))
                    .andExpect(model().attributeHasFieldErrors("form", "title", "body"))
                    .andExpect(model().attributeErrorCount("form", 2))
                    .andReturn().getResponse().getContentAsString();

            assertThat(html).as(path).contains("<div class=\"invalid-feedback\">Enter a title.</div>")
                    .contains("<div class=\"invalid-feedback\">Write the article text.</div>")
                    .doesNotContain("must be 5 to 150").doesNotContain("must be 20 to 10000");
        }
        verify(kbService, never()).create(any(), any(), any());
        verify(kbService, never()).update(any(), anyLong(), any(), any());
    }

    @Test
    void unicodeSpacesAroundTheTitleAndTheTextAreCutBeforeTheLimitsAreChecked() throws Exception {
        // Four visible characters padded to six, and nineteen padded to twenty-one.
        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "\u00A0Four\u00A0").param("categoryId", "3")
                        .param("body", "\u00A0" + "b".repeat(19) + "\u3000"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title", "body"));
        verify(kbService, never()).create(any(), any(), any());

        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "\u3000" + TITLE + "\u00A0")
                        .param("categoryId", "3").param("body", "\u200B" + BODY + "\u00A0\r\n"))
                .andExpect(redirectedUrl("/kb/manage"));

        KbArticleForm sent = formSentToCreate(TECH);
        assertThat(sent.getTitle()).isEqualTo(TITLE);
        assertThat(sent.getBody()).isEqualTo(BODY);
    }

    @Test
    void theLimitsOfTheTitleAndTheTextAreFieldErrors() throws Exception {
        // One below the minimum, and one above the maximum.
        for (String[] tooShortOrLong : List.of(new String[] {"Four", "b".repeat(19)},
                new String[] {"t".repeat(151), "b".repeat(10001)})) {
            String html = mvc.perform(postAs(TECH, "/kb/manage/new").param("title", tooShortOrLong[0])
                            .param("categoryId", "3").param("body", tooShortOrLong[1]))
                    .andExpect(status().isOk())
                    .andExpect(model().attributeHasFieldErrors("form", "title", "body"))
                    .andExpect(model().attributeErrorCount("form", 2))
                    .andReturn().getResponse().getContentAsString();

            assertThat(html).contains("The title must be 5 to 150 characters.")
                    .contains("The article text must be 20 to 10000 characters.");
        }
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void aTitleAndATextExactlyAtTheLimitsAreAccepted() throws Exception {
        when(kbService.create(eq(TECH), any(), eq(IP))).thenReturn(7L);

        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "Title").param("categoryId", "3")
                        .param("body", "b".repeat(20)))
                .andExpect(redirectedUrl("/kb/manage"));
        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "t".repeat(150)).param("categoryId", "3")
                        .param("body", "b".repeat(10000)))
                .andExpect(redirectedUrl("/kb/manage"));

        verify(kbService, times(2)).create(eq(TECH), any(), eq(IP));
    }

    @Test
    void aTextOf10000CharactersWithBrowserLineBreaksIsNotTooLong() throws Exception {
        when(kbService.create(eq(TECH), any(), eq(IP))).thenReturn(7L);
        // 4999 lines of one character and a last line of two: 10000 characters for the browser, 14999 on the wire.
        String body = "x\r\n".repeat(4999) + "xx";
        assertThat(body).hasSize(14999);

        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", TITLE).param("categoryId", "3")
                        .param("body", body))
                .andExpect(redirectedUrl("/kb/manage"));

        assertThat(formSentToCreate(TECH).getBody()).hasSize(KbArticleForm.BODY_MAX).doesNotContain("\r");
    }

    @Test
    void aFormWithErrorsKeepsWhatWasTyped() throws Exception {
        String html = mvc.perform(postAs(TECH, "/kb/manage/new").param("title", "Four").param("categoryId", "1")
                        .param("body", BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("value=\"Four\"").contains("<option value=\"1\" selected=\"selected\">Network</option>")
                .contains("Check that the power cable is pushed in.");
    }

    @Test
    void aCategoryThatIsNotANumberGetsTheNormalMessageNotAConversionError() throws Exception {
        String html = mvc.perform(postAs(TECH, "/kb/manage/new").param("title", TITLE)
                        .param("categoryId", "3 OR 1=1").param("body", BODY))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "categoryId"))
                .andExpect(model().attributeErrorCount("form", 1))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Choose a category.").doesNotContain("Failed to convert")
                .doesNotContain("java.lang").doesNotContain("3 OR 1=1");
        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void aCategoryThatIsNotOfferedIsAFieldError() throws Exception {
        mvc.perform(postAs(TECH, "/kb/manage/new").param("title", TITLE).param("categoryId", "99")
                        .param("body", BODY))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "categoryId"))
                .andExpect(model().attributeErrorCount("form", 1));

        verify(kbService, never()).create(any(), any(), any());
    }

    @Test
    void theServiceRefusingTheValuesIsAMessageOnTheFormAndNotAnErrorPage() throws Exception {
        when(kbService.create(eq(TECH), any(), eq(IP))).thenThrow(new IllegalArgumentException("Unknown category"));

        String html = mvc.perform(validForm(TECH, "/kb/manage/new"))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/form"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("This article could not be saved. Check the form and submit it again.")
                .doesNotContain("Unknown category").contains("value=\"" + TITLE + "\"");
    }

    // ---- edit ----

    @Test
    void theEditFormShowsTheStoredArticleAndPostsToItsOwnUrl() throws Exception {
        when(kbService.editForm(TECH, 6, IP)).thenReturn(storedForm());

        String html = mvc.perform(get("/kb/manage/6/edit").session(session(TECH)))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/form"))
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("<h1 class=\"h3 mb-3\">Edit article</h1>")
                .contains("action=\"/kb/manage/6/edit\"").contains("name=\"_csrf\" value=\"" + TOKEN + "\"")
                .contains("value=\"" + TITLE + "\"")
                .contains("<option value=\"3\" selected=\"selected\">Lab PC</option>")
                .contains("Check that the power cable is pushed in.").contains("Save changes")
                .doesNotContain("Save as draft");
    }

    @Test
    void aTechnicianOpeningOrSavingAnotherAuthorsArticleGetsThe404Page() throws Exception {
        // The service audits KB_ACCESS_DENIED itself and answers "not found"; here it ends as the 404 page.
        when(kbService.editForm(TECH, 1, IP)).thenThrow(new NotFoundException("Article not found"));
        when(kbService.update(eq(TECH), eq(1L), any(), eq(IP)))
                .thenThrow(new NotFoundException("Article not found"));

        mvc.perform(get("/kb/manage/1/edit").session(session(TECH))).andExpect(status().isNotFound());
        mvc.perform(validForm(TECH, "/kb/manage/1/edit")).andExpect(status().isNotFound());
        // With an invalid form too: the form of somebody else's article is never shown again.
        mvc.perform(postAs(TECH, "/kb/manage/1/edit").param("title", "").param("categoryId", "3")
                        .param("body", BODY))
                .andExpect(status().isNotFound());

        verify(kbService, times(2)).editForm(TECH, 1, IP);
    }

    @Test
    void forATechnicianSomebodyElsesArticleAndAnUnknownIdAreTheSamePage() throws Exception {
        // Article 1 exists and is somebody else's; nothing has the id 99. The service says the same for both.
        when(kbService.editForm(eq(TECH), anyLong(), eq(IP))).thenThrow(new NotFoundException("Article not found"));
        when(kbService.update(eq(TECH), anyLong(), any(), eq(IP)))
                .thenThrow(new NotFoundException("Article not found"));

        for (String method : List.of("GET", "POST", "POST without a title")) {
            var theirs = switch (method) {
                case "GET" -> get("/kb/manage/1/edit").session(session(TECH));
                case "POST" -> validForm(TECH, "/kb/manage/1/edit");
                default -> postAs(TECH, "/kb/manage/1/edit").param("title", "").param("body", BODY);
            };
            var unknown = switch (method) {
                case "GET" -> get("/kb/manage/99/edit").session(session(TECH));
                case "POST" -> validForm(TECH, "/kb/manage/99/edit");
                default -> postAs(TECH, "/kb/manage/99/edit").param("title", "").param("body", BODY);
            };

            var first = mvc.perform(theirs).andExpect(status().isNotFound()).andReturn().getResponse();
            var second = mvc.perform(unknown).andExpect(status().isNotFound()).andReturn().getResponse();

            assertThat(first.getContentAsString()).as(method).isEqualTo(second.getContentAsString());
        }
    }

    @Test
    void theEditFormOfAnUnknownArticleIs404AndABadIdIs400() throws Exception {
        when(kbService.editForm(ADMIN, 99, IP)).thenThrow(new NotFoundException("Article not found"));
        when(kbService.update(eq(ADMIN), eq(99L), any(), eq(IP)))
                .thenThrow(new NotFoundException("Article not found"));

        mvc.perform(get("/kb/manage/99/edit").session(session(ADMIN))).andExpect(status().isNotFound());
        mvc.perform(validForm(ADMIN, "/kb/manage/99/edit")).andExpect(status().isNotFound());
        mvc.perform(postAs(ADMIN, "/kb/manage/99/edit").param("title", "").param("body", BODY))
                .andExpect(status().isNotFound());
        mvc.perform(get("/kb/manage/abc/edit").session(session(ADMIN))).andExpect(status().isBadRequest());
        mvc.perform(postAs(ADMIN, "/kb/manage/abc/publish")).andExpect(status().isBadRequest());
    }

    @Test
    void aTechniciansEditGoesToTheServiceForTheIdInTheUrlAndSaysItIsADraftNow() throws Exception {
        when(kbService.update(eq(TECH), eq(6L), any(), eq(IP))).thenReturn(true);

        mvc.perform(validForm(TECH, "/kb/manage/6/edit"))
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Article updated. It is a draft until an admin publishes it."));

        ArgumentCaptor<KbArticleForm> form = ArgumentCaptor.forClass(KbArticleForm.class);
        verify(kbService).update(eq(TECH), eq(6L), form.capture(), eq(IP));
        assertThat(form.getValue().getTitle()).isEqualTo(TITLE);
        assertThat(form.getValue().getBody()).isEqualTo(BODY);
    }

    @Test
    void anAdminsEditSaysOnlyThatTheArticleWasUpdated() throws Exception {
        when(kbService.update(eq(ADMIN), eq(1L), any(), eq(IP))).thenReturn(true);

        mvc.perform(validForm(ADMIN, "/kb/manage/1/edit"))
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Article updated."));
    }

    @Test
    void savingWithoutAChangeSaysSo() throws Exception {
        when(kbService.update(eq(TECH), eq(6L), any(), eq(IP))).thenReturn(false);

        mvc.perform(validForm(TECH, "/kb/manage/6/edit"))
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Nothing was changed."));
    }

    @Test
    void anInvalidEditShowsTheFormAgainOnTheEditUrlAndSavesNothing() throws Exception {
        when(kbService.editForm(TECH, 6, IP)).thenReturn(storedForm());

        String html = mvc.perform(postAs(TECH, "/kb/manage/6/edit").param("title", "Four").param("categoryId", "3")
                        .param("body", "short"))
                .andExpect(status().isOk())
                .andExpect(view().name("kb/form"))
                .andExpect(model().attributeHasFieldErrors("form", "title", "body"))
                .andReturn().getResponse().getContentAsString();

        // What was typed, not what is stored, and still the edit page.
        assertThat(html).contains("action=\"/kb/manage/6/edit\"").contains("value=\"Four\"")
                .contains("The title must be 5 to 150 characters.").contains("Edit article");
        verify(kbService, never()).update(any(), anyLong(), any(), any());
    }

    // ---- publish and unpublish ----

    @Test
    void anAdminPublishesAndUnpublishesThroughTheServiceWithTheSessionUserAndThePathId() throws Exception {
        when(kbService.setPublished(ADMIN, 6, true, IP)).thenReturn(true);
        when(kbService.setPublished(ADMIN, 1, false, IP)).thenReturn(true);

        mvc.perform(postAs(ADMIN, "/kb/manage/6/publish"))
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Article published."));
        mvc.perform(postAs(ADMIN, "/kb/manage/1/unpublish"))
                .andExpect(redirectedUrl("/kb/manage"))
                .andExpect(flash().attribute("success", "Article unpublished. It is a draft again."));

        verify(kbService).setPublished(ADMIN, 6, true, IP);
        verify(kbService).setPublished(ADMIN, 1, false, IP);
    }

    @Test
    void theDirectionComesFromTheUrlAndNeverFromAParameter() throws Exception {
        when(kbService.setPublished(ADMIN, 6, false, IP)).thenReturn(true);

        mvc.perform(postAs(ADMIN, "/kb/manage/6/unpublish").param("published", "true").param("id", "1"))
                .andExpect(redirectedUrl("/kb/manage"));

        verify(kbService).setPublished(ADMIN, 6, false, IP);
        verify(kbService, never()).setPublished(any(), anyLong(), eq(true), any());
    }

    @Test
    void aSecondClickSaysThatTheArticleWasAlreadyInThatState() throws Exception {
        when(kbService.setPublished(ADMIN, 6, true, IP)).thenReturn(false);
        when(kbService.setPublished(ADMIN, 6, false, IP)).thenReturn(false);

        mvc.perform(postAs(ADMIN, "/kb/manage/6/publish"))
                .andExpect(flash().attribute("success", "This article is already published."));
        mvc.perform(postAs(ADMIN, "/kb/manage/6/unpublish"))
                .andExpect(flash().attribute("success", "This article is already a draft."));
    }

    @Test
    void publishingAnUnknownArticleIsThe404Page() throws Exception {
        when(kbService.setPublished(ADMIN, 99, true, IP)).thenThrow(new NotFoundException("Article not found"));

        mvc.perform(postAs(ADMIN, "/kb/manage/99/publish")).andExpect(status().isNotFound());
    }
}
