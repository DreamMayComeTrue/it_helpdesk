package com.rootcause.fixdesk.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** White space as Unicode knows it: what counts as nothing typed, and what is cut from the ends of a text. */
class UnicodeTextTest {

    private static final String EMOJI = "😀";

    // ---- what is blank ----

    @ParameterizedTest
    @ValueSource(ints = {
            ' ', '\t', '\n', '\r', 0x000B, 0x000C,
            // no-break space, ogham space mark, en quad to hair space, narrow no-break space
            0x00A0, 0x1680, 0x2000, 0x2003, 0x2009, 0x200A, 0x202F,
            // line and paragraph separator, medium mathematical space, ideographic space
            0x2028, 0x2029, 0x205F, 0x3000,
            // zero-width space, non-joiner, joiner, word joiner, zero-width no-break space
            0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF,
            // soft hyphen, Mongolian vowel separator, Hangul fillers, empty braille pattern
            0x00AD, 0x180E, 0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800,
            // control characters
            0x0000, 0x001F, 0x007F, 0x0085})
    void aCharacterThatShowsNothingIsBlank(int codePoint) {
        assertThat(UnicodeText.isBlank(codePoint)).isTrue();
        assertThat(UnicodeText.isBlank(Character.toString(codePoint))).isTrue();
        assertThat(UnicodeText.strip(Character.toString(codePoint))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {'a', 'Z', '0', '.', '-', '_', 0x00E9, 0x4E2D, 0x0E01, 0x0627, 0x1F600, 0x2764})
    void aCharacterAPersonCanSeeIsNotBlank(int codePoint) {
        assertThat(UnicodeText.isBlank(codePoint)).isFalse();
        assertThat(UnicodeText.isBlank(Character.toString(codePoint))).isFalse();
        assertThat(UnicodeText.strip(Character.toString(codePoint))).isEqualTo(Character.toString(codePoint));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   ", "\n\t ", "\u00A0", "\u00A0\u00A0\u00A0", "\u3000", "\u200B",
            "\u00A0 \u3000\n\u200B\uFEFF", "\r\n\u2028\u2029"})
    void textMadeOfNothingVisibleIsBlankAndStripsToNothing(String text) {
        assertThat(UnicodeText.isBlank(text)).isTrue();
        assertThat(UnicodeText.strip(text)).isEmpty();
    }

    @Test
    void nothingAtAllIsBlankAndStripsToAnEmptyTextNeverToNull() {
        assertThat(UnicodeText.isBlank((String) null)).isTrue();
        assertThat(UnicodeText.strip(null)).isNotNull().isEmpty();
    }

    // ---- what is cut ----

    @Test
    void blankCharactersAreCutFromBothEndsOnly() {
        assertThat(UnicodeText.strip("  hello  ")).isEqualTo("hello");
        assertThat(UnicodeText.strip("\u00A0hello\u00A0")).isEqualTo("hello");
        assertThat(UnicodeText.strip("\u3000\u200B\n hello\t\uFEFF\u2003")).isEqualTo("hello");
        // What stands between two visible characters stays as it was typed.
        assertThat(UnicodeText.strip(" a\u00A0b \n c\u200Bd ")).isEqualTo("a\u00A0b \n c\u200Bd");
    }

    @Test
    void textWithoutBlankEndsComesBackUnchanged() {
        assertThat(UnicodeText.strip("hello")).isEqualTo("hello");
        assertThat(UnicodeText.strip("Wi-Fi is down in Block A.")).isEqualTo("Wi-Fi is down in Block A.");
        assertThat(UnicodeText.isBlank("x")).isFalse();
    }

    @Test
    void aCharacterOutsideTheBasicPlaneIsNeverCutInTwo() {
        assertThat(UnicodeText.strip(EMOJI)).isEqualTo(EMOJI);
        assertThat(UnicodeText.strip("\u00A0" + EMOJI + "\u200B")).isEqualTo(EMOJI);
        assertThat(UnicodeText.strip(" " + EMOJI + " ok " + EMOJI + " ")).isEqualTo(EMOJI + " ok " + EMOJI);
        assertThat(UnicodeText.isBlank(EMOJI)).isFalse();
    }

    @Test
    void anUnpairedSurrogateIsKeptAsItCame() {
        // Half of a pair is not white space; it is left for the database to judge.
        assertThat(UnicodeText.strip(" \uD83D ")).isEqualTo("\uD83D");
        assertThat(UnicodeText.strip(" \uDE00 ")).isEqualTo("\uDE00");
    }

    @Test
    void lineBreaksInsideATextAreKept() {
        assertThat(UnicodeText.strip("\nFirst line.\nSecond line.\n")).isEqualTo("First line.\nSecond line.");
    }

    // ---- format characters ----

    @Test
    void everyFormatCharacterOfUnicodeIsBlank() {
        int found = 0;
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            if (Character.getType(codePoint) == Character.FORMAT) {
                found++;
                assertThat(UnicodeText.isBlank(codePoint)).as("U+%04X", codePoint).isTrue();
            }
        }
        // The direction marks, the embeddings, the isolates, the invisible operators and the tags alone are more.
        assertThat(found).isGreaterThan(100);
    }

    @ParameterizedTest
    @ValueSource(strings = {"‎", "‏", "‎‏‎", "‎‎‎‎‎", "؜",
            "‪‬", "⁦⁩", "⁡⁢⁣⁤", "͏", "️", "‍️",
            " ‎ ‮\n️͏"})
    void textMadeOfFormatCharactersOnlyIsBlankAndStripsToNothing(String text) {
        assertThat(UnicodeText.isBlank(text)).isTrue();
        assertThat(UnicodeText.strip(text)).isEmpty();
    }

    @Test
    void aTagCharacterOutsideTheBasicPlaneIsBlankAndIsCutAsAWhole() {
        String tagSpace = Character.toString(0xE0020);

        assertThat(UnicodeText.isBlank(0xE0020)).isTrue();
        assertThat(UnicodeText.isBlank(tagSpace + tagSpace)).isTrue();
        assertThat(UnicodeText.strip(tagSpace + "x" + tagSpace)).isEqualTo("x");
    }

    @Test
    void formatCharactersAreCutFromBothEndsAndKeptBetweenVisibleCharacters() {
        assertThat(UnicodeText.strip("‎hello‏")).isEqualTo("hello");
        assertThat(UnicodeText.strip("‫hello‬")).isEqualTo("hello");
        assertThat(UnicodeText.strip("‎ a‎b͏c⁦d⁩e ‏"))
                .isEqualTo("a‎b͏c⁦d⁩e");
    }

    @Test
    void anEmojiSequenceInsideOrdinaryTextIsKeptCharacterForCharacter() {
        // A family joined with U+200D, a heart with its selector U+FE0F, a keycap, a flag of two letters.
        String family = "👨‍👩‍👧";
        String heart = "❤️";
        String keycap = "1️⃣";
        String flag = "🇲🇾";
        for (String emoji : new String[] {family, heart, keycap, flag}) {
            String text = "Fixed " + emoji + " thanks";
            assertThat(UnicodeText.strip(text)).as(text).isEqualTo(text);
            assertThat(UnicodeText.strip(" ‎" + text + "‏ ")).as(text).isEqualTo(text);
            assertThat(UnicodeText.isBlank(text)).isFalse();
        }
        // A sequence that ends in something visible is whole at either end of the text too.
        assertThat(UnicodeText.strip(family)).isEqualTo(family);
        assertThat(UnicodeText.strip(heart + " thanks " + family)).isEqualTo(heart + " thanks " + family);
        assertThat(UnicodeText.strip(keycap)).isEqualTo(keycap);
        assertThat(UnicodeText.strip(flag)).isEqualTo(flag);
    }

    @Test
    void aSelectorAtTheVeryEndOfATextIsCutLikeAnyOtherBlankAndTheCharacterBeforeItStays() {
        // The ends are cut one character at a time, with no knowledge of emoji sequences: the heart
        // stays, without the selector that asked for its coloured form.
        assertThat(UnicodeText.strip("thanks ❤️")).isEqualTo("thanks ❤");
        assertThat(UnicodeText.strip("❤️")).isEqualTo("❤");
        assertThat(UnicodeText.isBlank("❤️")).isFalse();
    }
}
