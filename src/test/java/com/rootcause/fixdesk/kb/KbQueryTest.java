package com.rootcause.fixdesk.kb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What the search box sends, turned into the three texts the search uses: one to
 * show again, one for the natural language MATCH and one for the LIKE fallback.
 */
class KbQueryTest {

    // ---- display: trimmed and cut ----

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "   ", "\t", "\n", " \r\n \t "})
    void nothingTypedIsAnEmptyQuery(String raw) {
        KbQuery query = KbQuery.of(raw);

        assertThat(query.empty()).isTrue();
        assertThat(query.display()).isEmpty();
        assertThat(query.fulltext()).isEmpty();
        assertThat(query.fulltextUsable()).isFalse();
    }

    @Test
    void theTextIsTrimmedAndOtherwiseShownAsItWasTyped() {
        KbQuery query = KbQuery.of("  cannot connect to Wi-Fi  ");

        assertThat(query.empty()).isFalse();
        assertThat(query.display()).isEqualTo("cannot connect to Wi-Fi");
    }

    @Test
    void aQueryOfExactly100CharactersIsKeptWhole() {
        String hundred = "a".repeat(100);

        assertThat(KbQuery.of(hundred).display()).isEqualTo(hundred).hasSize(KbQuery.MAX_LENGTH);
    }

    @Test
    void aQueryOf101CharactersIsCutTo100() {
        String query = "a".repeat(100) + "b";

        assertThat(KbQuery.of(query).display()).isEqualTo("a".repeat(100)).doesNotContain("b");
    }

    @Test
    void aVeryLongQueryIsCutBeforeAnythingElseIsBuiltFromIt() {
        KbQuery query = KbQuery.of("printer ".repeat(5000));

        assertThat(query.display()).hasSizeLessThanOrEqualTo(100);
        assertThat(query.fulltext()).hasSizeLessThanOrEqualTo(100);
        // Nothing to escape here, so the pattern is the text and its two wildcards.
        assertThat(query.likePattern()).hasSizeLessThanOrEqualTo(102);
    }

    @Test
    void theLimitCountsWhatIsLeftAfterTrimming() {
        String hundred = "b".repeat(100);

        assertThat(KbQuery.of("     " + hundred + "     ").display()).isEqualTo(hundred);
    }

    @Test
    void aCutNeverLeavesASpaceAtTheEnd() {
        // Character 100 is a space.
        String query = "a".repeat(99) + " tail";

        assertThat(KbQuery.of(query).display()).isEqualTo("a".repeat(99));
    }

    @Test
    void aCutNeverLeavesHalfOfATwoCharCharacter() {
        // The 100th and 101st chars are the two halves of one character.
        String query = "a".repeat(99) + "\uD83D\uDE00" + "tail";

        String display = KbQuery.of(query).display();

        assertThat(display).isEqualTo("a".repeat(99));
        assertThat(Character.isHighSurrogate(display.charAt(display.length() - 1))).isFalse();
    }

    // ---- fulltext: letters, digits and single spaces ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            // typed                        | sent to MATCH
            "+printer                       | printer",
            "-printer                       | printer",
            "printer*                       | printer",
            "\"faculty office\"             | faculty office",
            "(printer lab)                  | printer lab",
            "~printer                       | printer",
            "<printer >lab                  | printer lab",
            "printer @5                     | printer 5",
            "+\"printer\" -lab* @x          | printer lab x",
            "+printer +(>lab <office) ~pc*  | printer lab office pc",
            "a+b-c*d\"e(f)g~h<i>j@k         | a b c d e f g h i j k",
            "100% sure_thing                | 100 sure thing",
            "C:\\temp\\file                 | C temp file",
            "what's wrong?                  | what s wrong",
            "printer; DROP TABLE kb_articles | printer DROP TABLE kb articles",
            "Wi-Fi                          | Wi Fi",
            "' OR '1'='1                    | OR 1 1",
    })
    void everyOperatorAndPunctuationMarkBecomesASpace(String typed, String expected) {
        KbQuery query = KbQuery.of(typed);

        assertThat(query.fulltext()).isEqualTo(expected);
        assertThat(query.fulltext()).doesNotContainPattern("[+\\-*\"()~<>@%_\\\\';!?:.,]");
    }

    @Test
    void aQueryOfOperatorsOnlyHasNothingForTheFullTextSearch() {
        KbQuery query = KbQuery.of("+ - * \" ( ) ~ < > @");

        assertThat(query.empty()).as("something was typed").isFalse();
        assertThat(query.fulltext()).isEmpty();
        assertThat(query.fulltextUsable()).isFalse();
        // The fallback still looks for exactly what was typed.
        assertThat(query.likePattern()).isEqualTo("%+ - * \" ( ) ~ < > @%");
    }

    @Test
    void whitespaceOfEveryKindCollapsesToSingleSpaces() {
        assertThat(KbQuery.of("printer \t  lab\n\nwifi").fulltext()).isEqualTo("printer lab wifi");
    }

    @Test
    void lettersAndDigitsOfEveryScriptAreKept() {
        assertThat(KbQuery.of("pencetak rosak 2").fulltext()).isEqualTo("pencetak rosak 2");
        assertThat(KbQuery.of("caf\u00e9 r\u00e9seau").fulltext()).isEqualTo("caf\u00e9 r\u00e9seau");
        assertThat(KbQuery.of("\u6253\u5370\u673a").fulltext()).isEqualTo("\u6253\u5370\u673a");
        assertThat(KbQuery.of("\u0637\u0627\u0628\u0639\u0629 \u0663").fulltext())
                .isEqualTo("\u0637\u0627\u0628\u0639\u0629 \u0663");
    }

    // ---- fulltextUsable: a word of at least three characters ----

    @ParameterizedTest
    @CsvSource({
            "a,          false",
            "pc,         false",
            "a b cd ef,  false",
            "Wi-Fi,      false",
            "x+y,        false",
            "wifi,       true",
            "the,        true",
            "abc,        true",
            "my pc is slow, true",
            "+\"printer\" -lab* @x, true",
            "123,        true",
    })
    void theFullTextSearchIsUsedOnlyWhenAWordHasAtLeastThreeCharacters(String typed, boolean usable) {
        assertThat(KbQuery.of(typed).fulltextUsable()).as(typed).isEqualTo(usable);
    }

    @Test
    void aOneAndATwoCharacterQueryStillHaveALikePattern() {
        assertThat(KbQuery.of("a").likePattern()).isEqualTo("%a%");
        assertThat(KbQuery.of("pc").likePattern()).isEqualTo("%pc%");
    }

    @Test
    void wordsTheIndexLeavesOutStillCountAsUsableBecauseTheFallbackCoversThem() {
        // "the" and "for" are in MySQL's stopword list: the MATCH finds nothing and LIKE runs next.
        KbQuery query = KbQuery.of("the for");

        assertThat(query.fulltextUsable()).isTrue();
        assertThat(query.likePattern()).isEqualTo("%the for%");
    }

    // ---- likePattern: "!" is the escape character ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // typed        | pattern for LIKE ? ESCAPE '!'
            "printer        | %printer%",
            "100%           | %100!%%",
            "%              | %!%%",
            "%%             | %!%!%%",
            "lab_pc         | %lab!_pc%",
            "_              | %!_%",
            "wow!           | %wow!!%",
            "!%_            | %!!!%!_%",
            "50% off_now!   | %50!% off!_now!!%",
    })
    void percentUnderscoreAndTheEscapeCharacterItselfAreEscaped(String typed, String pattern) {
        assertThat(KbQuery.of(typed).likePattern()).isEqualTo(pattern);
    }

    @Test
    void aBackslashIsOrdinaryTextBecauseTheEscapeCharacterIsNotTheBackslash() {
        // With ESCAPE '!' in the SQL, "\" has no meaning in the pattern, so it is passed on unchanged
        // and never doubles up with the character after it.
        assertThat(KbQuery.of("C:\\temp").likePattern()).isEqualTo("%C:\\temp%");
        assertThat(KbQuery.of("\\").likePattern()).isEqualTo("%\\%");
        assertThat(KbQuery.of("\\%").likePattern()).isEqualTo("%\\!%%");
        assertThat(KbQuery.of("\\_").likePattern()).isEqualTo("%\\!_%");
        assertThat(KbQuery.of("C:\\temp").fulltext()).doesNotContain("\\");
    }

    @Test
    void aPatternNeverEndsInALoneEscapeCharacterAndItsOnlyWildcardsAreTheTwoAtTheEnds() {
        for (String typed : new String[] {"!", "a!", "%", "_", "a%b_c!d", "!!!", "%_%_", "100% (sure) + more_"}) {
            String pattern = KbQuery.of(typed).likePattern();
            String inner = pattern.substring(1, pattern.length() - 1);

            // Read the inside pair by pair: every "!" is followed by the character it protects.
            StringBuilder plain = new StringBuilder();
            for (int i = 0; i < inner.length(); i++) {
                char c = inner.charAt(i);
                if (c == '!') {
                    assertThat(i + 1).as("a lone escape at the end of " + pattern).isLessThan(inner.length());
                    plain.append(inner.charAt(++i));
                } else {
                    assertThat(c).as("an unescaped wildcard in " + pattern).isNotIn('%', '_');
                    plain.append(c);
                }
            }
            assertThat(plain).as("unescaping gives back what was typed").hasToString(typed);
            assertThat(pattern).startsWith("%").endsWith("%");
        }
    }

    @Test
    void quotesAndSqlWordsStayInTheLikeTextBecauseItIsOnlyEverABoundParameter() {
        KbQuery query = KbQuery.of("' OR '1'='1' --");

        assertThat(query.display()).isEqualTo("' OR '1'='1' --");
        assertThat(query.likePattern()).isEqualTo("%' OR '1'='1' --%");
    }

    @Test
    void theLikeTextIsBuiltFromTheCutText() {
        String query = "%".repeat(150);

        // 100 characters, each escaped, between the two wildcards.
        assertThat(KbQuery.of(query).likePattern()).isEqualTo("%" + "!%".repeat(100) + "%");
    }
}
