package com.rootcause.fixdesk.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.CategoryDao;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Second review round: lengths after Unicode trimming in the service, and the preview at its boundaries. */
class KbQaRound2Test {

    private static final String IP = "10.0.0.1";
    private static final long LAB_PC = 3;
    private static final String TITLE = "Lab PC will not start";
    private static final String BODY = "Check that the power cable is pushed in.";
    private static final String EMOJI = "😀";

    private static final SessionUser TECH = new SessionUser(20, "Mei Ling", Role.TECHNICIAN);

    private final KbDao kbDao = mock(KbDao.class);
    private final CategoryDao categoryDao = mock(CategoryDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final KbServiceImpl service = new KbServiceImpl(kbDao, categoryDao, audit,
            Clock.fixed(Instant.parse("2026-12-08T02:00:00Z"), ZoneId.of("Asia/Kuala_Lumpur")));

    @BeforeEach
    void theCategoryExists() {
        when(categoryDao.exists(LAB_PC)).thenReturn(true);
        when(kbDao.insert(anyString(), anyString(), anyLong(), anyLong())).thenReturn(42L);
    }

    private static KbArticleForm form(String title, String body) {
        KbArticleForm form = new KbArticleForm();
        form.setTitle(title);
        form.setCategoryId(LAB_PC);
        form.setBody(body);
        return form;
    }

    private void refused(KbArticleForm form) {
        assertThatThrownBy(() -> service.create(TECH, form, IP)).isInstanceOf(IllegalArgumentException.class);
        verify(kbDao, never()).insert(any(), any(), anyLong(), anyLong());
    }

    // ---- title: 5 to 150 characters once Unicode spaces are cut ----

    @Test
    void aTitleOfFourLettersPaddedWithUnicodeSpacesIsTooShort() {
        refused(form(" 　abcd​﻿", BODY));
    }

    @Test
    void aTitleOfFiveLettersPaddedWithUnicodeSpacesIsStoredWithoutThem() {
        service.create(TECH, form(" 　abcde​", BODY), IP);

        verify(kbDao).insert("abcde", BODY, LAB_PC, TECH.id());
    }

    @Test
    void aFiveCharacterTitleWithANoBreakSpaceInsideIsKeptAsTyped() {
        service.create(TECH, form("ab cd", BODY), IP);

        verify(kbDao).insert("ab cd", BODY, LAB_PC, TECH.id());
    }

    @Test
    void aTitleOf150PlusPaddingFits() {
        String full = "t".repeat(150);
        service.create(TECH, form("　" + full + " ", BODY), IP);
        verify(kbDao).insert(full, BODY, LAB_PC, TECH.id());
    }

    @Test
    void aTitleOf151PlusPaddingDoesNotFit() {
        refused(form("　" + "t".repeat(151) + " ", BODY));
    }

    // ---- text: 20 to 10000 characters once Unicode spaces are cut ----

    @Test
    void aTextOfNineteenCharactersPaddedWithZeroWidthSpacesIsTooShort() {
        refused(form(TITLE, "​​" + "b".repeat(19) + "​﻿"));
    }

    @Test
    void aTextOfTwentyCharactersPaddedWithIdeographicSpacesIsStoredWithoutThem() {
        String twenty = "b".repeat(20);
        service.create(TECH, form(TITLE, "　\n" + twenty + "\n　"), IP);

        verify(kbDao).insert(TITLE, twenty, LAB_PC, TECH.id());
    }

    @Test
    void aTextOf10000PlusPaddingFits() {
        String full = "b".repeat(10000);
        service.create(TECH, form(TITLE, " " + full + " "), IP);
        verify(kbDao).insert(TITLE, full, LAB_PC, TECH.id());
    }

    @Test
    void aTextOf10001PlusPaddingDoesNotFit() {
        refused(form(TITLE, " " + "b".repeat(10001) + " "));
    }

    @Test
    void aTitleOfOnlyDirectionMarksIsRefused() {
        refused(form("‎‏‎‏‎", BODY));
    }

    // ---- the search preview at its boundaries ----

    @ParameterizedTest
    @CsvSource({"0, false", "1, false", "199, false", "200, false", "201, true", "202, true"})
    void theDotsAppearOnlyWhenA201stCharacterExists(int length, boolean dots) {
        for (String unit : new String[] {"a", EMOJI, "é", "中"}) {
            String snippet = unit.repeat(length);
            String preview = new KbSearchResult(1, "t", snippet, "c", 0).preview();

            assertThat(preview.endsWith("...")).as(unit + " x " + length).isEqualTo(dots);
            String shown = dots ? preview.substring(0, preview.length() - 3) : preview;
            assertThat(shown.codePointCount(0, shown.length())).as(unit + " x " + length)
                    .isEqualTo(Math.min(length, KbSearchResult.SNIPPET_LENGTH));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 199, 200})
    void aCutNeverLeavesHalfOfASurrogatePairWhateverLettersComeFirst(int letters) {
        // Letters first, then emoji: the cut falls on every possible offset of the pair.
        String snippet = "a".repeat(letters) + EMOJI.repeat(201);
        String preview = new KbSearchResult(1, "t", snippet, "c", 0).preview();
        String shown = preview.substring(0, preview.length() - 3);

        assertThat(preview).endsWith("...");
        assertThat(Character.isHighSurrogate(shown.charAt(shown.length() - 1))).isFalse();
        assertThat(shown.codePoints().allMatch(Character::isValidCodePoint)).isTrue();
        assertThat(shown.codePointCount(0, shown.length())).isEqualTo(200);
    }

    @Test
    void anEmptyOrMissingSnippetIsAnEmptyPreview() {
        assertThat(new KbSearchResult(1, "t", null, "c", 0).preview()).isEmpty();
        assertThat(new KbSearchResult(1, "t", "", "c", 0).preview()).isEmpty();
    }

    @Test
    void theCreateIsAuditedWithTheCategoryOnlyAfterTrimming() {
        service.create(TECH, form(" " + TITLE + " ", "​" + BODY), IP);

        verify(audit).log(eq(TECH.id()), eq("KB_ARTICLE_CREATED"), eq("KB_ARTICLE"), eq(42L), eq("category=3"),
                eq(IP));
    }
}
