package com.rootcause.fixdesk.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Category;
import com.rootcause.fixdesk.ticket.CategoryDao;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Transactional;

/** The knowledge base with a mocked DAO, a mocked audit log and a fixed clock. */
class KbServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final long ARTICLE_ID = 6;
    private static final long NETWORK = 1;
    private static final long LAB_PC = 3;
    private static final String TITLE = "Lab PC will not start";
    private static final String BODY = "Check that the power cable is pushed in.\nThen hold the power button.";
    private static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");
    private static final Instant NOW_INSTANT = Instant.parse("2026-12-08T02:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(NOW_INSTANT, ZONE);
    private static final LocalDateTime WRITTEN = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser AUTHOR = new SessionUser(20, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Noraini", Role.ADMIN);

    private final KbDao kbDao = mock(KbDao.class);
    private final CategoryDao categoryDao = mock(CategoryDao.class);
    private final AuditService audit = mock(AuditService.class);

    private final KbServiceImpl service = new KbServiceImpl(kbDao, categoryDao, audit,
            Clock.fixed(NOW_INSTANT, ZONE));

    @BeforeEach
    void theSeededCategoriesExist() {
        when(categoryDao.exists(NETWORK)).thenReturn(true);
        when(categoryDao.exists(LAB_PC)).thenReturn(true);
    }

    // ---- fixtures ----

    /** An article written by the technician with id 20. */
    private static KbArticle article(boolean published) {
        return new KbArticle(ARTICLE_ID, TITLE, BODY, LAB_PC, "Lab PC", AUTHOR.id(), "Mei Ling", published, 4,
                WRITTEN, null);
    }

    private void stored(KbArticle article) {
        when(kbDao.findById(article.id())).thenReturn(Optional.of(article));
    }

    private static KbArticleForm form(String title, Long categoryId, String body) {
        KbArticleForm form = new KbArticleForm();
        form.setTitle(title);
        form.setCategoryId(categoryId);
        form.setBody(body);
        return form;
    }

    /** The stored article, unchanged. */
    private static KbArticleForm sameForm() {
        return form(TITLE, LAB_PC, BODY);
    }

    private static KbSearchResult result(long id, String title) {
        return new KbSearchResult(id, title, "Start of the text.", "Network", 3);
    }

    private void nothingWasWritten() {
        verify(kbDao, never()).insert(any(), any(), anyLong(), anyLong());
        verify(kbDao, never()).updateByAdmin(anyLong(), any(), any(), anyLong(), any());
        verify(kbDao, never()).updateByAuthor(anyLong(), anyLong(), any(), any(), anyLong(), any());
        verify(kbDao, never()).setPublished(anyLong(), anyBoolean(), any());
        verify(kbDao, never()).incrementViews(anyLong());
    }

    private void nothingWasAudited() {
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    private void onlyThisWasAudited(SessionUser actor, String action, Long entityId, String detail, String ip) {
        verify(audit).log(actor.id(), action, "KB_ARTICLE", entityId, detail, ip);
        verifyNoMoreInteractions(audit);
    }

    // ---- search: the three branches ----

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void nothingTypedListsTheMostViewedPublishedArticlesAndIsNotASearch(String raw) {
        List<KbSearchResult> mostViewed = List.of(result(1, "Connect to the faculty Wi-Fi"));
        when(kbDao.latest(20)).thenReturn(mostViewed);

        KbSearchView view = service.search(USER, raw);

        assertThat(view.searched()).isFalse();
        assertThat(view.query()).isEmpty();
        assertThat(view.results()).isEqualTo(mostViewed);
        verify(kbDao).latest(20);
        verify(kbDao, never()).search(any(), anyInt());
        verify(kbDao, never()).searchLike(any(), anyInt());
    }

    @Test
    void aWordOfThreeCharactersOrMoreGoesToTheFullTextSearchAndAHitEndsThere() {
        List<KbSearchResult> hits = List.of(result(4, "Print from your laptop"));
        when(kbDao.search("printer", 20)).thenReturn(hits);

        KbSearchView view = service.search(USER, "  printer ");

        assertThat(view.searched()).isTrue();
        assertThat(view.query()).isEqualTo("printer");
        assertThat(view.results()).isEqualTo(hits);
        verify(kbDao).search("printer", 20);
        verify(kbDao, never()).searchLike(any(), anyInt());
        verify(kbDao, never()).latest(anyInt());
    }

    @Test
    void aFullTextSearchWithoutAHitFallsBackToLike() {
        List<KbSearchResult> hits = List.of(result(1, "Connect to the faculty Wi-Fi"));
        when(kbDao.search("the", 20)).thenReturn(List.of());
        when(kbDao.searchLike("%the%", 20)).thenReturn(hits);

        KbSearchView view = service.search(USER, "the");

        assertThat(view.results()).isEqualTo(hits);
        InOrder order = inOrder(kbDao);
        order.verify(kbDao).search("the", 20);
        order.verify(kbDao).searchLike("%the%", 20);
        verifyNoMoreInteractions(kbDao);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "pc", "Wi-Fi", "+ - *"})
    void aQueryWithoutAWordOfThreeCharactersSkipsTheFullTextSearch(String typed) {
        when(kbDao.searchLike(anyString(), eq(20))).thenReturn(List.of(result(5, "Request software")));

        KbSearchView view = service.search(USER, typed);

        assertThat(view.searched()).isTrue();
        assertThat(view.results()).hasSize(1);
        verify(kbDao, never()).search(any(), anyInt());
        verify(kbDao).searchLike("%" + typed + "%", 20);
        verifyNoMoreInteractions(kbDao);
    }

    @Test
    void operatorsNeverReachTheFullTextSearchAndGiveNoError() {
        when(kbDao.search(anyString(), eq(20))).thenReturn(List.of(result(4, "Print from your laptop")));

        KbSearchView view = service.search(USER, "+\"printer\" -lab* @x");

        // Shown again as typed; searched for without a single operator.
        assertThat(view.query()).isEqualTo("+\"printer\" -lab* @x");
        assertThat(view.results()).hasSize(1);
        verify(kbDao).search("printer lab x", 20);
    }

    @Test
    void theLikeFallbackGetsTheEscapedTextAndNeverARawWildcard() {
        service.search(USER, "100%_done!");

        verify(kbDao).search("100 done", 20);
        verify(kbDao).searchLike("%100!%!_done!!%", 20);
    }

    @Test
    void noMatchAnywhereIsAnEmptySearchedResultAndNeverMoreThanTwoQueries() {
        KbSearchView view = service.search(USER, "zzzz");

        assertThat(view.searched()).isTrue();
        assertThat(view.query()).isEqualTo("zzzz");
        assertThat(view.results()).isEmpty();
        verify(kbDao).search("zzzz", 20);
        verify(kbDao).searchLike("%zzzz%", 20);
        verifyNoMoreInteractions(kbDao);
    }

    @Test
    void aQueryOf101CharactersIsCutTo100BeforeItIsSearchedFor() {
        service.search(USER, "a".repeat(100) + "b");

        ArgumentCaptor<String> fulltext = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> pattern = ArgumentCaptor.forClass(String.class);
        verify(kbDao).search(fulltext.capture(), eq(20));
        verify(kbDao).searchLike(pattern.capture(), eq(20));
        assertThat(fulltext.getValue()).isEqualTo("a".repeat(100));
        assertThat(pattern.getValue()).isEqualTo("%" + "a".repeat(100) + "%");
    }

    @Test
    void everyRoleSearchesTheSamePublishedArticlesAndSearchingIsNeverAudited() {
        when(kbDao.search("printer", 20)).thenReturn(List.of(result(4, "Print from your laptop")));

        for (SessionUser viewer : List.of(USER, AUTHOR, ADMIN)) {
            assertThat(service.search(viewer, "printer").results()).hasSize(1);
        }

        // The DAO has no search that could return a draft: the role never chooses the statement.
        assertThat(Arrays.stream(KbDao.class.getMethods()).map(Method::getName))
                .contains("search", "searchLike", "latest")
                .noneMatch(name -> name.toLowerCase().contains("draft"));
        nothingWasAudited();
        nothingWasWritten();
    }

    @Test
    void nobodyLoggedInSearchesNothing() {
        assertThatThrownBy(() -> service.search(null, "printer")).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.read(null, ARTICLE_ID)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(kbDao);
    }

    // ---- read: drafts and the view count ----

    @Test
    void aPublishedArticleIsShownToEveryRoleAndCountsOneViewEachTime() {
        stored(article(true));

        for (SessionUser viewer : List.of(USER, OTHER_TECH, AUTHOR, ADMIN)) {
            KbArticle shown = service.read(viewer, ARTICLE_ID);

            assertThat(shown.title()).isEqualTo(TITLE);
            // The count on the page includes this visit.
            assertThat(shown.viewCount()).isEqualTo(5);
        }

        verify(kbDao, org.mockito.Mockito.times(4)).incrementViews(ARTICLE_ID);
        // Views are not audited.
        nothingWasAudited();
    }

    @Test
    void aDraftIs404ForAUser() {
        stored(article(false));

        assertThatThrownBy(() -> service.read(USER, ARTICLE_ID)).isInstanceOf(NotFoundException.class)
                .hasMessage("Article not found");

        verify(kbDao, never()).incrementViews(anyLong());
    }

    @Test
    void aDraftIs404ForAnotherTechnician() {
        stored(article(false));

        assertThatThrownBy(() -> service.read(OTHER_TECH, ARTICLE_ID)).isInstanceOf(NotFoundException.class);

        verify(kbDao, never()).incrementViews(anyLong());
    }

    @Test
    void aDraftLooksExactlyLikeAnArticleThatDoesNotExist() {
        stored(article(false));
        when(kbDao.findById(99)).thenReturn(Optional.empty());

        Throwable draft = org.assertj.core.api.Assertions.catchThrowable(() -> service.read(USER, ARTICLE_ID));
        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(() -> service.read(USER, 99));

        assertThat(draft).isInstanceOf(NotFoundException.class);
        assertThat(missing).isInstanceOf(NotFoundException.class).hasMessage(draft.getMessage());
    }

    @Test
    void aDraftIsShownToItsAuthorAndToAnAdminWithoutCountingAView() {
        stored(article(false));

        for (SessionUser viewer : List.of(AUTHOR, ADMIN)) {
            KbArticle shown = service.read(viewer, ARTICLE_ID);

            assertThat(shown.published()).isFalse();
            assertThat(shown.viewCount()).isEqualTo(4);
        }

        verify(kbDao, never()).incrementViews(anyLong());
    }

    @Test
    void anAuthorWhoIsAUserNowNoLongerSeesTheDraft() {
        stored(article(false));
        SessionUser demoted = new SessionUser(AUTHOR.id(), "Mei Ling", Role.USER);

        assertThatThrownBy(() -> service.read(demoted, ARTICLE_ID)).isInstanceOf(NotFoundException.class);
    }

    // ---- the manage list ----

    @Test
    void anAdminGetsEveryArticleAndATechnicianOnlyTheirOwn() {
        List<KbManageRow> all = List.of(
                new KbManageRow(6, TITLE, "Lab PC", "Mei Ling", AUTHOR.id(), false, 0, WRITTEN),
                new KbManageRow(1, "Connect to the faculty Wi-Fi", "Network", "Farid", 21, true, 9, WRITTEN));
        when(kbDao.listAll(200)).thenReturn(all);
        when(kbDao.listByAuthor(AUTHOR.id(), 200)).thenReturn(all.subList(0, 1));

        assertThat(service.manageList(ADMIN, IP)).isEqualTo(all);
        assertThat(service.manageList(AUTHOR, IP)).extracting(KbManageRow::id).containsExactly(6L);

        verify(kbDao).listAll(200);
        verify(kbDao).listByAuthor(AUTHOR.id(), 200);
        verifyNoMoreInteractions(kbDao);
        nothingWasAudited();
    }

    @Test
    void aUserNeverGetsTheManageListAndTheAttemptIsAuditedWithTheAddressOfTheRequest() {
        assertThatThrownBy(() -> service.manageList(USER, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.manageList(null, IP)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(kbDao);
        onlyThisWasAudited(USER, "KB_ACCESS_DENIED", null, "list", IP);
    }

    @Test
    void theCategoriesComeFromTheTicketCategories() {
        List<Category> categories = List.of(new Category(4, "Account"), new Category(1, "Network"));
        when(categoryDao.findAll()).thenReturn(categories);

        assertThat(service.categories()).isEqualTo(categories);
    }

    // ---- the edit form ----

    @Test
    void theEditFormIsFilledInForTheAuthorAndForAnAdmin() {
        stored(article(true));

        for (SessionUser actor : List.of(AUTHOR, ADMIN)) {
            KbArticleForm form = service.editForm(actor, ARTICLE_ID, IP);

            assertThat(form.getTitle()).isEqualTo(TITLE);
            assertThat(form.getCategoryId()).isEqualTo(LAB_PC);
            assertThat(form.getBody()).isEqualTo(BODY);
        }
        nothingWasAudited();
    }

    @Test
    void aTechnicianOpeningTheEditFormOfAnotherAuthorsArticleIsNotFoundAndAudited() {
        stored(article(false));

        // Not "forbidden": that would tell the technician that an article with this id exists.
        assertThatThrownBy(() -> service.editForm(OTHER_TECH, ARTICLE_ID, IP))
                .isInstanceOf(NotFoundException.class);

        onlyThisWasAudited(OTHER_TECH, "KB_ACCESS_DENIED", ARTICLE_ID, "edit", IP);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void forATechnicianSomebodyElsesArticleLooksExactlyLikeOneThatDoesNotExist(boolean published) {
        stored(article(published));
        when(kbDao.findById(99)).thenReturn(Optional.empty());
        KbArticleForm changed = form("Lab PC does not start", LAB_PC, BODY);

        Throwable notTheirsOpen = catchThrowable(() -> service.editForm(OTHER_TECH, ARTICLE_ID, IP));
        Throwable unknownOpen = catchThrowable(() -> service.editForm(OTHER_TECH, 99, IP));
        Throwable notTheirsSave = catchThrowable(() -> service.update(OTHER_TECH, ARTICLE_ID, changed, IP));
        Throwable unknownSave = catchThrowable(() -> service.update(OTHER_TECH, 99, changed, IP));

        for (Throwable answer : List.of(notTheirsOpen, notTheirsSave, unknownSave)) {
            assertThat(answer).hasSameClassAs(unknownOpen).hasMessage(unknownOpen.getMessage());
        }
        assertThat(unknownOpen).isExactlyInstanceOf(NotFoundException.class);
        // Only the attempts at an article that exists are recorded.
        verify(audit, times(2)).log(OTHER_TECH.id(), "KB_ACCESS_DENIED", "KB_ARTICLE", ARTICLE_ID, "edit", IP);
        verifyNoMoreInteractions(audit);
        nothingWasWritten();
    }

    @Test
    void anAdminIsNeverToldNotFoundForAnArticleThatExists() {
        stored(article(true));

        assertThat(service.editForm(ADMIN, ARTICLE_ID, IP).getTitle()).isEqualTo(TITLE);
        nothingWasAudited();
    }

    @Test
    void aUserOpeningAnEditFormIsRefusedBeforeTheArticleIsRead() {
        assertThatThrownBy(() -> service.editForm(USER, ARTICLE_ID, IP)).isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(kbDao);
        onlyThisWasAudited(USER, "KB_ACCESS_DENIED", ARTICLE_ID, "edit", IP);
    }

    @Test
    void theEditFormOfAnUnknownArticleIs404() {
        when(kbDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.editForm(ADMIN, 99, IP)).isInstanceOf(NotFoundException.class);
        nothingWasAudited();
    }

    // ---- create ----

    @Test
    void aTechnicianAndAnAdminCreateADraftWrittenByThemselves() {
        when(kbDao.insert(TITLE, BODY, LAB_PC, AUTHOR.id())).thenReturn(7L);
        when(kbDao.insert(TITLE, BODY, LAB_PC, ADMIN.id())).thenReturn(8L);

        assertThat(service.create(AUTHOR, sameForm(), IP)).isEqualTo(7L);
        assertThat(service.create(ADMIN, sameForm(), IP)).isEqualTo(8L);

        verify(audit).log(AUTHOR.id(), "KB_ARTICLE_CREATED", "KB_ARTICLE", 7L, "category=3", IP);
        verify(audit).log(ADMIN.id(), "KB_ARTICLE_CREATED", "KB_ARTICLE", 8L, "category=3", IP);
        verifyNoMoreInteractions(audit);
        // The DAO's insert has no published flag to pass: even an admin's new article is a draft.
        verify(kbDao, never()).setPublished(anyLong(), anyBoolean(), any());
    }

    @Test
    void theStoredTextIsTrimmedAndItsLineBreaksArePlain() {
        when(kbDao.insert(any(), any(), anyLong(), anyLong())).thenReturn(7L);

        service.create(AUTHOR, form("  " + TITLE + " ", LAB_PC, "\r\n  First line of the text.\r\nSecond line.\r  "), IP);

        verify(kbDao).insert(TITLE, "First line of the text.\nSecond line.", LAB_PC, AUTHOR.id());
    }

    @Test
    void unicodeSpacesAroundTheTitleAndTheTextAreNotStoredAndTheOnesInsideAre() {
        when(kbDao.insert(any(), any(), anyLong(), anyLong())).thenReturn(7L);

        service.create(AUTHOR, form("\u00A0\u3000Lab\u00A0PC will not start\u200B", LAB_PC,
                "\uFEFF\r\nFirst line of the text.\r\nSecond line.\u00A0\u3000"), IP);

        verify(kbDao).insert("Lab\u00A0PC will not start", "First line of the text.\nSecond line.", LAB_PC,
                AUTHOR.id());
    }

    @Test
    void aTitleOrATextOfUnicodeSpacesOnlyIsRefusedAsMissing() {
        // No-break, ideographic and zero-width spaces are long enough for the limits but hold nothing.
        List<KbArticleForm> refused = List.of(
                form("\u00A0".repeat(5), LAB_PC, BODY),
                form("\u3000".repeat(20), LAB_PC, BODY),
                form("\u200B".repeat(20), LAB_PC, BODY),
                form(" \u00A0\u3000\u200B\uFEFF ", LAB_PC, BODY),
                // Four visible characters, padded to six: still shorter than five.
                form("\u00A0Four\u00A0", LAB_PC, BODY),
                form(TITLE, LAB_PC, "\u00A0".repeat(20)),
                form(TITLE, LAB_PC, "\u3000".repeat(40)),
                form(TITLE, LAB_PC, "\u200B\r\n".repeat(30)),
                // Nineteen visible characters, padded to twenty-one.
                form(TITLE, LAB_PC, "\u00A0" + "b".repeat(19) + "\u00A0"));
        for (KbArticleForm form : refused) {
            assertThatThrownBy(() -> service.create(AUTHOR, form, IP)).isInstanceOf(IllegalArgumentException.class);
        }
        stored(article(false));
        for (KbArticleForm form : refused) {
            assertThatThrownBy(() -> service.update(AUTHOR, ARTICLE_ID, form, IP))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void theSameTextWithUnicodeSpacesAroundItIsNotAChange() {
        stored(article(true));

        boolean changed = service.update(AUTHOR, ARTICLE_ID,
                form("\u00A0" + TITLE + "\u3000", LAB_PC, "\u200B" + BODY + "\u00A0\n"), IP);

        assertThat(changed).isFalse();
        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void aUserCannotCreateAnArticle() {
        assertThatThrownBy(() -> service.create(USER, sameForm(), IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.create(null, sameForm(), IP)).isInstanceOf(ForbiddenException.class);

        nothingWasWritten();
        onlyThisWasAudited(USER, "KB_ACCESS_DENIED", null, "create", IP);
    }

    @Test
    void theLimitsOfTheFormAreCheckedAgainInTheService() {
        String title150 = "t".repeat(150);
        String body10000 = "b".repeat(10000);
        when(kbDao.insert(any(), any(), anyLong(), anyLong())).thenReturn(7L);

        // At the limits: saved.
        service.create(AUTHOR, form("Title", LAB_PC, "b".repeat(20)), IP);
        service.create(AUTHOR, form(title150, LAB_PC, body10000), IP);
        verify(kbDao).insert("Title", "b".repeat(20), LAB_PC, AUTHOR.id());
        verify(kbDao).insert(title150, body10000, LAB_PC, AUTHOR.id());

        // One past them, missing, or only spaces: refused.
        List<KbArticleForm> refused = List.of(
                form("Four", LAB_PC, BODY),
                form(title150 + "t", LAB_PC, BODY),
                form(null, LAB_PC, BODY),
                form("     ", LAB_PC, BODY),
                form(TITLE, LAB_PC, "b".repeat(19)),
                form(TITLE, LAB_PC, body10000 + "b"),
                form(TITLE, LAB_PC, null),
                form(TITLE, LAB_PC, " ".repeat(40)),
                form(TITLE, null, BODY));
        for (KbArticleForm form : refused) {
            assertThatThrownBy(() -> service.create(AUTHOR, form, IP)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> service.create(AUTHOR, null, IP)).isInstanceOf(IllegalArgumentException.class);

        verify(kbDao, org.mockito.Mockito.times(2)).insert(any(), any(), anyLong(), anyLong());
        verify(audit, org.mockito.Mockito.times(2)).log(any(), eq("KB_ARTICLE_CREATED"), any(), any(), any(), any());
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aCategoryThatDoesNotExistIsRefused() {
        when(categoryDao.exists(99)).thenReturn(false);

        assertThatThrownBy(() -> service.create(AUTHOR, form(TITLE, 99L, BODY), IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void noTitleAndNoTextEverReachTheAuditLog() {
        String title = "A title nobody should find in the log";
        String body = "A text nobody should find in the log either.";
        when(kbDao.insert(any(), any(), anyLong(), anyLong())).thenReturn(7L);
        when(kbDao.updateByAuthor(anyLong(), anyLong(), any(), any(), anyLong(), any())).thenReturn(1);
        when(kbDao.updateByAdmin(anyLong(), any(), any(), anyLong(), any())).thenReturn(1);
        when(kbDao.setPublished(anyLong(), anyBoolean(), any())).thenReturn(1);
        stored(article(true));

        service.create(AUTHOR, form(title, NETWORK, body), IP);
        service.update(AUTHOR, ARTICLE_ID, form(title, NETWORK, body), IP);
        service.update(ADMIN, ARTICLE_ID, form(title, NETWORK, body), IP);
        service.setPublished(ADMIN, ARTICLE_ID, true, IP);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit, org.mockito.Mockito.times(4)).log(any(), anyString(), eq("KB_ARTICLE"), any(),
                detail.capture(), eq(IP));
        // Created, updated by the author, updated by the admin, published.
        assertThat(detail.getAllValues()).containsExactly("category=1",
                "changed: title, body, category draft=true", "changed: title, body, category", null);
        for (String written : detail.getAllValues()) {
            if (written != null) {
                assertThat(written).doesNotContain("nobody").doesNotContain(TITLE).doesNotContain("power cable")
                        .matches("category=\\d+|changed: [a-z, ]+( draft=true)?");
            }
        }
    }

    // ---- update ----

    @Test
    void anAdminEditsAnyArticleAndItStaysPublished() {
        stored(article(true));
        when(kbDao.updateByAdmin(ARTICLE_ID, "Lab PC does not start", BODY, LAB_PC, NOW)).thenReturn(1);

        boolean changed = service.update(ADMIN, ARTICLE_ID, form("Lab PC does not start", LAB_PC, BODY), IP);

        assertThat(changed).isTrue();
        verify(kbDao).updateByAdmin(ARTICLE_ID, "Lab PC does not start", BODY, LAB_PC, NOW);
        // The admin's statement does not touch the published flag, and the author's is never used.
        verify(kbDao, never()).updateByAuthor(anyLong(), anyLong(), any(), any(), anyLong(), any());
        verify(kbDao, never()).setPublished(anyLong(), anyBoolean(), any());
        onlyThisWasAudited(ADMIN, "KB_ARTICLE_UPDATED", ARTICLE_ID, "changed: title", IP);
    }

    @Test
    void aTechnicianEditingTheirOwnPublishedArticleReturnsItToDraft() {
        stored(article(true));
        when(kbDao.updateByAuthor(ARTICLE_ID, AUTHOR.id(), TITLE, "A new text of twenty characters.", NETWORK, NOW))
                .thenReturn(1);

        boolean changed = service.update(AUTHOR, ARTICLE_ID,
                form(TITLE, NETWORK, "A new text of twenty characters."), IP);

        assertThat(changed).isTrue();
        // The statement that names the author and writes published = FALSE.
        verify(kbDao).updateByAuthor(ARTICLE_ID, AUTHOR.id(), TITLE, "A new text of twenty characters.", NETWORK,
                NOW);
        verify(kbDao, never()).updateByAdmin(anyLong(), any(), any(), anyLong(), any());
        onlyThisWasAudited(AUTHOR, "KB_ARTICLE_UPDATED", ARTICLE_ID, "changed: body, category draft=true", IP);
    }

    @Test
    void aTechnicianEditingTheirOwnDraftLeavesItADraftAndTheDetailDoesNotSayItChangedState() {
        stored(article(false));
        when(kbDao.updateByAuthor(anyLong(), anyLong(), any(), any(), anyLong(), any())).thenReturn(1);

        service.update(AUTHOR, ARTICLE_ID, form("Lab PC does not start", NETWORK, "A new text of twenty characters."),
                IP);

        onlyThisWasAudited(AUTHOR, "KB_ARTICLE_UPDATED", ARTICLE_ID, "changed: title, body, category", IP);
    }

    @Test
    void aTechnicianEditingAnotherAuthorsArticleIsNotFoundAuditedAndNothingIsWritten() {
        stored(article(true));

        assertThatThrownBy(() -> service.update(OTHER_TECH, ARTICLE_ID,
                form("Lab PC does not start", LAB_PC, BODY), IP)).isInstanceOf(NotFoundException.class);

        nothingWasWritten();
        onlyThisWasAudited(OTHER_TECH, "KB_ACCESS_DENIED", ARTICLE_ID, "edit", IP);
    }

    @Test
    void theRefusalComesBeforeTheFormIsEvenLookedAt() {
        stored(article(true));

        // An invalid form from a technician who may not edit this article: 404, not a validation answer.
        assertThatThrownBy(() -> service.update(OTHER_TECH, ARTICLE_ID, form(null, null, null), IP))
                .isInstanceOf(NotFoundException.class);
        // And for a user, who may never use the route at all, it stays 403.
        assertThatThrownBy(() -> service.update(USER, ARTICLE_ID, form(null, null, null), IP))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void anUpdateThatMatchesNoRowOfThatAuthorIsNotFoundAndAudited() {
        // The article changed hands between the read and the UPDATE: the SQL guard has the last word.
        stored(article(false));
        when(kbDao.updateByAuthor(anyLong(), anyLong(), any(), any(), anyLong(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.update(AUTHOR, ARTICLE_ID,
                form("Lab PC does not start", LAB_PC, BODY), IP)).isInstanceOf(NotFoundException.class);

        onlyThisWasAudited(AUTHOR, "KB_ACCESS_DENIED", ARTICLE_ID, "edit", IP);
    }

    @Test
    void aUserCannotUpdateAnArticle() {
        assertThatThrownBy(() -> service.update(USER, ARTICLE_ID, sameForm(), IP))
                .isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(kbDao);
        onlyThisWasAudited(USER, "KB_ACCESS_DENIED", ARTICLE_ID, "edit", IP);
    }

    @Test
    void savingWithoutAChangeWritesNothingAndAPublishedArticleStaysPublished() {
        stored(article(true));

        assertThat(service.update(AUTHOR, ARTICLE_ID, sameForm(), IP)).isFalse();
        assertThat(service.update(ADMIN, ARTICLE_ID, sameForm(), IP)).isFalse();

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void storedLineBreaksOfAnotherKindAreNotAChange() {
        // Rows that did not come through the form may hold CR LF; the form always sends LF.
        KbArticle stored = new KbArticle(ARTICLE_ID, TITLE, BODY.replace("\n", "\r\n"), LAB_PC, "Lab PC",
                AUTHOR.id(), "Mei Ling", true, 4, WRITTEN, null);
        stored(stored);

        assertThat(service.update(AUTHOR, ARTICLE_ID, sameForm(), IP)).isFalse();

        nothingWasWritten();
    }

    @Test
    void anInvalidEditIsRefusedAndNothingIsWritten() {
        stored(article(true));

        assertThatThrownBy(() -> service.update(AUTHOR, ARTICLE_ID, form("Four", LAB_PC, BODY), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(ADMIN, ARTICLE_ID, form(TITLE, 99L, BODY), IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    @Test
    void updatingAnUnknownArticleIs404() {
        when(kbDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(ADMIN, 99, sameForm(), IP)).isInstanceOf(NotFoundException.class);

        nothingWasWritten();
        nothingWasAudited();
    }

    // ---- publish and unpublish ----

    @Test
    void anAdminPublishesADraft() {
        stored(article(false));
        when(kbDao.setPublished(ARTICLE_ID, true, NOW)).thenReturn(1);

        assertThat(service.setPublished(ADMIN, ARTICLE_ID, true, IP)).isTrue();

        verify(kbDao).setPublished(ARTICLE_ID, true, NOW);
        onlyThisWasAudited(ADMIN, "KB_ARTICLE_PUBLISHED", ARTICLE_ID, null, IP);
    }

    @Test
    void anAdminUnpublishesAPublishedArticle() {
        stored(article(true));
        when(kbDao.setPublished(ARTICLE_ID, false, NOW)).thenReturn(1);

        assertThat(service.setPublished(ADMIN, ARTICLE_ID, false, IP)).isTrue();

        onlyThisWasAudited(ADMIN, "KB_ARTICLE_UNPUBLISHED", ARTICLE_ID, null, IP);
    }

    @Test
    void publishingTwiceChangesOneRowOnceAndIsAuditedOnce() {
        stored(article(false));
        when(kbDao.setPublished(ARTICLE_ID, true, NOW)).thenReturn(1, 0);

        assertThat(service.setPublished(ADMIN, ARTICLE_ID, true, IP)).isTrue();
        assertThat(service.setPublished(ADMIN, ARTICLE_ID, true, IP)).as("already published").isFalse();

        onlyThisWasAudited(ADMIN, "KB_ARTICLE_PUBLISHED", ARTICLE_ID, null, IP);
    }

    @Test
    void aTechnicianCannotPublishOrUnpublishEvenTheirOwnArticle() {
        stored(article(false));

        assertThatThrownBy(() -> service.setPublished(AUTHOR, ARTICLE_ID, true, IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.setPublished(AUTHOR, ARTICLE_ID, false, IP))
                .isInstanceOf(ForbiddenException.class);

        // Refused before the article is read.
        verifyNoInteractions(kbDao);
        verify(audit, org.mockito.Mockito.times(2)).log(AUTHOR.id(), "KB_ACCESS_DENIED", "KB_ARTICLE", ARTICLE_ID,
                "publish", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aUserCannotPublish() {
        assertThatThrownBy(() -> service.setPublished(USER, ARTICLE_ID, true, IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.setPublished(null, ARTICLE_ID, true, IP))
                .isInstanceOf(ForbiddenException.class);

        verifyNoInteractions(kbDao);
        onlyThisWasAudited(USER, "KB_ACCESS_DENIED", ARTICLE_ID, "publish", IP);
    }

    @Test
    void publishingAnUnknownArticleIs404() {
        when(kbDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setPublished(ADMIN, 99, true, IP)).isInstanceOf(NotFoundException.class);

        verify(kbDao, never()).setPublished(anyLong(), anyBoolean(), any());
        nothingWasAudited();
    }

    // ---- the shape of the service ----

    @Test
    void aRefusedAttemptKeepsItsAuditRowBecauseTheTransactionIsNotRolledBack() throws Exception {
        for (String name : List.of("create", "update", "setPublished")) {
            Method method = Arrays.stream(KbServiceImpl.class.getDeclaredMethods())
                    .filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            Transactional transactional = method.getAnnotation(Transactional.class);

            assertThat(transactional).as(name + " is transactional").isNotNull();
            assertThat(transactional.noRollbackFor()).as(name).contains(ForbiddenException.class);
        }
    }

    @Test
    void theAuditRowOfATechniciansAttemptAtSomebodyElsesArticleIsKeptAlthoughTheAnswerIsNotFound() throws Exception {
        Transactional transactional = KbServiceImpl.class
                .getMethod("update", SessionUser.class, long.class, KbArticleForm.class, String.class)
                .getAnnotation(Transactional.class);

        // The refusal is audited and then answered as "not found": that exception must not roll back either.
        assertThat(transactional.noRollbackFor())
                .containsExactlyInAnyOrder(ForbiddenException.class, NotFoundException.class);
        // Opening the form writes nothing but that audit row and has no transaction to roll back.
        assertThat(KbServiceImpl.class.getMethod("editForm", SessionUser.class, long.class, String.class)
                .getAnnotation(Transactional.class)).isNull();
        assertThat(KbServiceImpl.class.getAnnotation(Transactional.class)).isNull();
    }

    @Test
    void theServiceHasNoWayToDeleteAnArticle() {
        assertThat(Arrays.stream(KbService.class.getMethods()).map(Method::getName))
                .containsExactlyInAnyOrder("search", "read", "manageList", "categories", "editForm", "create",
                        "update", "setPublished");
        assertThat(Arrays.stream(KbDao.class.getMethods()).map(Method::getName))
                .noneMatch(name -> name.toLowerCase().contains("delete") || name.toLowerCase().contains("remove"));
    }
}
