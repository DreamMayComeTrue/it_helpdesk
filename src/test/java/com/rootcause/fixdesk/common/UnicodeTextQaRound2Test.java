package com.rootcause.fixdesk.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Second review round: the edges of what UnicodeText counts as nothing typed. */
class UnicodeTextQaRound2Test {

    /**
     * Format characters that draw nothing at all: left-to-right and right-to-left marks,
     * the Arabic letter mark, the bidi embeddings and isolates, the invisible operators,
     * the combining grapheme joiner, a variation selector and the tag space.
     */
    @ParameterizedTest
    @ValueSource(ints = {0x200E, 0x200F, 0x061C, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068,
            0x2069, 0x2061, 0x2062, 0x2063, 0x2064, 0x034F, 0xFE0F, 0xE0020})
    void aFormatCharacterThatDrawsNothingIsBlank(int codePoint) {
        assertThat(UnicodeText.isBlank(Character.toString(codePoint))).isTrue();
        assertThat(UnicodeText.strip("x" + Character.toString(codePoint))).isEqualTo("x");
    }

    @Test
    void ordinaryTextWithUnicodeSpacesInsideIsKeptCharacterForCharacter() {
        String[] kept = {
                "Wi Fi is down",
                "プリンタ　故障",
                "join​ed",
                "a⁠b",
                "😀 😀",
                "Room 3.14",
                // A mark between two visible characters stays where it was typed.
                "a‎b",
        };
        for (String text : kept) {
            assertThat(UnicodeText.strip(text)).as(text).isEqualTo(text);
            assertThat(UnicodeText.isBlank(text)).as(text).isFalse();
        }
    }

    @Test
    void aSingleVisibleCharacterBetweenLongRunsOfBlanksIsAllThatIsLeft() {
        String padding = " 　​﻿ ".repeat(2000);
        assertThat(UnicodeText.strip(padding + "x" + padding)).isEqualTo("x");
        assertThat(UnicodeText.isBlank(padding)).isTrue();
    }

    @Test
    void aSurrogatePairAtEitherEndNextToBlanksIsNeverCutInTwo() {
        String emoji = "😀";
        String stripped = UnicodeText.strip("​" + emoji + "　");
        assertThat(stripped).isEqualTo(emoji);
        assertThat(Character.isHighSurrogate(stripped.charAt(stripped.length() - 1))).isFalse();
    }
}
