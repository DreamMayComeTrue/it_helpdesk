package com.rootcause.fixdesk.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.CategoryDao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Edge cases of Module 6: odd search text, odd ids, limits with surrogate pairs, no-op edits. */
class KbEdgeCasesQaTest {

    private static final String IP = "10.0.0.9";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 30);
    private static final String EMOJI = "😀";
    private static final String BODY = "Turn it off and on again, then check the cable.";

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final KbDao kbDao = mock(KbDao.class);
    private final CategoryDao categoryDao = mock(CategoryDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final Clock clock = Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
    private final KbServiceImpl service = new KbServiceImpl(kbDao, categoryDao, audit, clock);

    private static KbArticle article(long id, long authorId, boolean published, String title, String body) {
        return new KbArticle(id, title, body, 1, "Network", authorId, "Farid", published, 3, NOW, null);
    }

    private static KbArticleForm form(String title, Long categoryId, String body) {
        KbArticleForm form = new KbArticleForm();
        form.setTitle(title);
        form.setCategoryId(categoryId);
        form.setBody(body);
        return form;
    }

    // ---- KbQuery ----

    @Test
    void theOperatorExampleOfTheAcceptanceCriteriaIsHarmless() {
        KbQuery q = KbQuery.of("+\"x\" -y*");

        assertThat(q.fulltext()).isEqualTo("x y");
        assertThat(q.fulltextUsable()).isFalse();
        assertThat(q.likePattern()).isEqualTo("%+\"x\" -y*%");
    }

    @Test
    void eachSpecialCharacterIsStrippedForMatchAndEscapedForLike() {
        String[][] cases = {
                {"C++", "C", "%C++%"},
                {"100%", "100", "%100!%%"},
                {"a_b", "a b", "%a!_b%"},
                {"!", "", "%!!%"},
                {"(printer) ~<>@", "printer", "%(printer) ~<>@%"},
                {"'; DROP TABLE kb_articles; --", "DROP TABLE kb articles", "%'; DROP TABLE kb!_articles; --%"},
                {"back\\slash", "back slash", "%back\\slash%"},
                {"\"quoted\"", "quoted", "%\"quoted\"%"}};
        for (String[] c : cases) {
            KbQuery q = KbQuery.of(c[0]);
            assertThat(q.fulltext()).as(c[0]).isEqualTo(c[1]);
            assertThat(q.likePattern()).as(c[0]).isEqualTo(c[2]);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "     ", "\t\n", "　"})
    void onlySpacesIsAnEmptyQuery(String raw) {
        assertThat(KbQuery.of(raw).empty()).isTrue();
    }

    @Test
    void mixedCaseIsKeptAsTyped() {
        assertThat(KbQuery.of("WiFi Printer").fulltext()).isEqualTo("WiFi Printer");
    }

    @Test
    void nonLatinWordsAreKeptAndCountByCharacter() {
        assertThat(KbQuery.of("打印机").fulltextUsable()).isTrue();
        assertThat(KbQuery.of("pencetak rosak").fulltextUsable()).isTrue();
        assertThat(KbQuery.of("打印").fulltextUsable()).isFalse();
    }

    @Test
    void emojiOnlyHasNoFullTextWordAndGoesToLike() {
        KbQuery q = KbQuery.of(EMOJI.repeat(3));

        assertThat(q.empty()).isFalse();
        assertThat(q.fulltext()).isEmpty();
        assertThat(q.fulltextUsable()).isFalse();
        assertThat(q.likePattern()).isEqualTo("%" + EMOJI.repeat(3) + "%");
    }

    @Test
    void aCutInsideASurrogatePairDropsTheWholeCharacter() {
        String raw = "a".repeat(99) + EMOJI + "zzz";

        KbQuery q = KbQuery.of(raw);

        assertThat(q.display()).isEqualTo("a".repeat(99));
    }

    @Test
    void exactly100CharactersPlusTrailingSpacesIsKeptWhole() {
        String hundred = "p".repeat(100);
        assertThat(KbQuery.of(hundred + "    ").display()).isEqualTo(hundred);
        assertThat(KbQuery.of(hundred + "q").display()).isEqualTo(hundred);
    }

    // ---- search through the service ----

    @Test
    void onlySpacesListsTheMostViewedAndIsNoSearch() {
        when(kbDao.latest(20)).thenReturn(List.of());

        KbSearchView view = service.search(USER, "    ");

        assertThat(view.searched()).isFalse();
        assertThat(view.query()).isEmpty();
        verify(kbDao, never()).search(anyString(), anyInt());
        verify(kbDao, never()).searchLike(anyString(), anyInt());
    }

    @Test
    void aStopwordOnlyQueryWithNoFullTextHitFallsBackToLikeOnce() {
        when(kbDao.search("the", 20)).thenReturn(List.of());
        when(kbDao.searchLike("%the%", 20)).thenReturn(List.of());

        KbSearchView view = service.search(TECH, "the");

        assertThat(view.searched()).isTrue();
        verify(kbDao).search("the", 20);
        verify(kbDao).searchLike("%the%", 20);
    }

    @Test
    void anEmojiQueryGoesStraightToLike() {
        service.search(USER, EMOJI);

        verify(kbDao, never()).search(anyString(), anyInt());
        verify(kbDao).searchLike("%" + EMOJI + "%", 20);
    }

    // ---- reading ----

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE})
    void anImpossibleIdIsNotFoundAndCountsNoView(long id) {
        when(kbDao.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.read(USER, id)).isInstanceOf(NotFoundException.class);

        verify(kbDao, never()).incrementViews(anyLong());
    }

    // ---- create and edit limits ----

    @Test
    void aTitleOf75EmojiIs150CharsAndFitsWhileOneMoreLetterDoesNot() {
        when(categoryDao.exists(1)).thenReturn(true);
        when(kbDao.insert(anyString(), anyString(), anyLong(), anyLong())).thenReturn(9L);

        service.create(TECH, form(EMOJI.repeat(75), 1L, BODY), IP);
        assertThatThrownBy(() -> service.create(TECH, form(EMOJI.repeat(75) + "a", 1L, BODY), IP))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTitleThatIsTooShortOnceTrimmedIsRefused() {
        when(categoryDao.exists(1)).thenReturn(true);

        assertThatThrownBy(() -> service.create(TECH, form("  abcd   ", 1L, BODY), IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(kbDao, never()).insert(anyString(), anyString(), anyLong(), anyLong());
    }

    @Test
    void aBodyOf20CharactersWithCrLfCountsEachBreakOnce() {
        when(categoryDao.exists(1)).thenReturn(true);
        String nineteenAndBreak = "aaaaaaaaa\r\nbbbbbbbbbb"; // 19 letters plus one break = 20

        service.create(TECH, form("Valid title", 1L, nineteenAndBreak), IP);

        verify(kbDao).insert("Valid title", "aaaaaaaaa\nbbbbbbbbbb", 1L, TECH.id());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MAX_VALUE})
    void anUnknownCategoryIsRefused(long categoryId) {
        when(categoryDao.exists(categoryId)).thenReturn(false);

        assertThatThrownBy(() -> service.create(ADMIN, form("Valid title", categoryId, BODY), IP))
                .isInstanceOf(IllegalArgumentException.class);
        verify(kbDao, never()).insert(anyString(), anyString(), anyLong(), anyLong());
    }

    @Test
    void anAdminSavingTheSameTextWithExtraSpacesChangesNothing() {
        when(kbDao.findById(4)).thenReturn(Optional.of(article(4, TECH.id(), true, "Valid title", BODY)));
        when(categoryDao.exists(1)).thenReturn(true);

        boolean changed = service.update(ADMIN, 4, form("  Valid title  ", 1L, "\n" + BODY + "  "), IP);

        assertThat(changed).isFalse();
        verify(kbDao, never()).updateByAdmin(anyLong(), anyString(), anyString(), anyLong(), any());
        verifyNoInteractions(audit);
    }

    @Test
    void aTechnicianPublishingAMissingArticleIs403NotA404AndNothingIsRead() {
        assertThatThrownBy(() -> service.setPublished(TECH, 999, true, IP)).isInstanceOf(ForbiddenException.class);

        verify(kbDao, never()).findById(anyLong());
        verify(kbDao, never()).setPublished(anyLong(), anyBoolean(), any());
        verify(audit).log(TECH.id(), "KB_ACCESS_DENIED", "KB_ARTICLE", 999L, "publish", IP);
    }

    @Test
    void unpublishingTwiceChangesOneRowOnce() {
        when(kbDao.findById(2)).thenReturn(Optional.of(article(2, TECH.id(), true, "Valid title", BODY)));
        when(kbDao.setPublished(2, false, NOW)).thenReturn(1, 0);

        assertThat(service.setPublished(ADMIN, 2, false, IP)).isTrue();
        assertThat(service.setPublished(ADMIN, 2, false, IP)).isFalse();

        verify(audit).log(ADMIN.id(), "KB_ARTICLE_UNPUBLISHED", "KB_ARTICLE", 2L, null, IP);
    }

    // ---- preview ----

    @Test
    void aShortSnippetHasNoDots() {
        assertThat(new KbSearchResult(1, "t", "short", "c", 0).preview()).isEqualTo("short");
        assertThat(new KbSearchResult(1, "t", null, "c", 0).preview()).isEmpty();
    }

    /**
     * QA-3: LEFT(body, n) counts characters (code points) in MySQL, and so does preview(). A
     * body of 120 emoji (120 characters, 240 UTF-16 units) is shown whole and gets no "...".
     */
    @Test
    void aShortBodyWithSurrogatePairsGetsNoDots() {
        assertThat(new KbSearchResult(1, "t", EMOJI.repeat(120), "c", 0).preview()).isEqualTo(EMOJI.repeat(120));
    }

    @Test
    void aBodyOfExactlyTwoHundredCharactersIsShownWholeWithoutDots() {
        // The DAO selects 201 characters; a snippet of 200 is a body that ends there.
        String letters = "a".repeat(200);
        String emoji = EMOJI.repeat(200);

        assertThat(new KbSearchResult(1, "t", letters, "c", 0).preview()).isEqualTo(letters);
        assertThat(new KbSearchResult(1, "t", emoji, "c", 0).preview()).isEqualTo(emoji);
    }

    @Test
    void aBodyThatGoesOnIsCutAtTwoHundredCharactersAndGetsDots() {
        assertThat(new KbSearchResult(1, "t", "a".repeat(201), "c", 0).preview())
                .isEqualTo("a".repeat(200) + "...");
        // Counted in characters: the cut never lands inside a surrogate pair.
        assertThat(new KbSearchResult(1, "t", EMOJI.repeat(201), "c", 0).preview())
                .isEqualTo(EMOJI.repeat(200) + "...");
        assertThat(new KbSearchResult(1, "t", "a".repeat(199) + EMOJI + "b", "c", 0).preview())
                .isEqualTo("a".repeat(199) + EMOJI + "...");
    }

    @Test
    void theDotsFollowTheLastWordAndNotASpaceOrALineBreak() {
        assertThat(new KbSearchResult(1, "t", "word ".repeat(40) + "w", "c", 0).preview())
                .isEqualTo("word ".repeat(39) + "word...");
        assertThat(new KbSearchResult(1, "t", "a".repeat(198) + "\n\nNext paragraph", "c", 0).preview())
                .isEqualTo("a".repeat(198) + "...");
    }
}
