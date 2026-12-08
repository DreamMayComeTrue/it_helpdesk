package com.rootcause.fixdesk.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The export file: no cell is ever a formula, and the file opens as UTF-8 in a spreadsheet. */
class CsvWriterTest {

    private static String text(byte[] file) {
        // Without the three bytes of the byte order mark.
        return new String(file, 3, file.length - 3, StandardCharsets.UTF_8);
    }

    // ---- one cell ----

    @Test
    void aCellThatStartsLikeAFormulaGetsAnApostropheInFront() {
        assertThat(CsvWriter.cell("=1+1")).isEqualTo("\"'=1+1\"");
        assertThat(CsvWriter.cell("-2")).isEqualTo("\"'-2\"");
        assertThat(CsvWriter.cell("@x")).isEqualTo("\"'@x\"");
        assertThat(CsvWriter.cell("\tx")).isEqualTo("\"'\tx\"");
        assertThat(CsvWriter.cell("+1")).isEqualTo("\"'+1\"");
        assertThat(CsvWriter.cell("\rx")).isEqualTo("\"'\rx\"");
    }

    @Test
    void aQuoteInsideACellIsDoubled() {
        assertThat(CsvWriter.cell("a\"b")).isEqualTo("\"a\"\"b\"");
        assertThat(CsvWriter.cell("\"")).isEqualTo("\"\"\"\"");
    }

    @Test
    void noValueIsAnEmptyCell() {
        assertThat(CsvWriter.cell(null)).isEqualTo("\"\"");
        assertThat(CsvWriter.cell("")).isEqualTo("\"\"");
    }

    @Test
    void ordinaryTextIsOnlyPutInQuotes() {
        assertThat(CsvWriter.cell("Projector flickers in Lecture Room 2"))
                .isEqualTo("\"Projector flickers in Lecture Room 2\"");
        assertThat(CsvWriter.cell("17")).isEqualTo("\"17\"");
        // A sign or an "at" that is not the first character starts nothing.
        assertThat(CsvWriter.cell("a=b")).isEqualTo("\"a=b\"");
        assertThat(CsvWriter.cell("Wi-Fi")).isEqualTo("\"Wi-Fi\"");
        assertThat(CsvWriter.cell("x@y")).isEqualTo("\"x@y\"");
    }

    @Test
    void aCommaOrALineBreakStaysInsideTheQuotes() {
        assertThat(CsvWriter.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(CsvWriter.cell("line one\nline two")).isEqualTo("\"line one\nline two\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "=HYPERLINK(\"http://example.invalid\",\"open\")",
            "=cmd|' /C calc'!A0",
            "+SUM(1,2)",
            "-1+1",
            "@SUM(1)",
            "\t=1+1",
            "\r=1+1",
    })
    void aFormulaTypedAsATitleIsShownAsText(String title) {
        String cell = CsvWriter.cell(title);

        // After the opening quote comes the apostrophe, never the character that starts a formula.
        assertThat(cell).startsWith("\"'").endsWith("\"");
        assertThat(cell.charAt(1)).isEqualTo('\'');
        // The quotes inside are doubled, so the cell cannot end early and start a second one.
        String inside = cell.substring(1, cell.length() - 1);
        assertThat(inside.replace("\"\"", "")).doesNotContain("\"");
    }

    // ---- a sign behind white space, an invisible character, or in its full-width form ----

    @ParameterizedTest
    @ValueSource(strings = {
            // A no-break space, a zero-width space, a byte order mark, a line feed, an ordinary space.
            " =1+1",
            "​=1+1",
            "﻿@x",
            "\n=1+1",
            " =1+1",
            // The full-width equals, plus, minus and "at".
            "＝1+1",
            "＋1",
            "－1",
            "＠x",
            // Several of them in a row, and a full-width sign behind them.
            "  ​\n-2",
            "　＝1+1",
            "\u0001+1",
    })
    void aSignBehindWhiteSpaceOrInFullWidthIsShownAsTextToo(String title) {
        // The apostrophe comes first; the text itself, with its leading characters, is kept as it is.
        assertThat(CsvWriter.cell(title)).isEqualTo("\"'" + title + "\"");
    }

    @Test
    void eachOfTheReportedValuesStartsWithTheApostrophe() {
        for (String value : List.of(" =1+1", "​=1+1", "﻿@x", "\n=1+1", " =1+1", "＝1+1",
                "＋1", "－1", "＠x")) {
            assertThat(CsvWriter.cell(value)).as(value).startsWith("\"'");
        }
    }

    @Test
    void textWithASignLaterInTheCellIsStillNotPrefixed() {
        assertThat(CsvWriter.cell(" a=b")).isEqualTo("\" a=b\"");
        assertThat(CsvWriter.cell(" Wi-Fi is down")).isEqualTo("\" Wi-Fi is down\"");
        assertThat(CsvWriter.cell("\nx@y")).isEqualTo("\"\nx@y\"");
        assertThat(CsvWriter.cell("Room 2 ＝ lab")).isEqualTo("\"Room 2 ＝ lab\"");
        assertThat(CsvWriter.cell(" 2026-12-08 09:05")).isEqualTo("\" 2026-12-08 09:05\"");
        // Full-width letters and digits are text, not signs.
        assertThat(CsvWriter.cell("１＋１")).isEqualTo("\"１＋１\"");
    }

    @Test
    void aCellOfOnlyWhiteSpaceIsUnchanged() {
        assertThat(CsvWriter.cell(" ")).isEqualTo("\" \"");
        assertThat(CsvWriter.cell("   ")).isEqualTo("\"   \"");
        assertThat(CsvWriter.cell("\n")).isEqualTo("\"\n\"");
        assertThat(CsvWriter.cell(" ​﻿")).isEqualTo("\" ​﻿\"");
        assertThat(CsvWriter.cell(" \t")).isEqualTo("\" \t\"");
    }

    @Test
    void aTabOrACarriageReturnInTheFirstPlaceKeepsItsApostrophe() {
        assertThat(CsvWriter.cell("\t")).isEqualTo("\"'\t\"");
        assertThat(CsvWriter.cell("\r")).isEqualTo("\"'\r\"");
        assertThat(CsvWriter.cell("\tplain")).isEqualTo("\"'\tplain\"");
        assertThat(CsvWriter.cell("\r\nplain")).isEqualTo("\"'\r\nplain\"");
    }

    @Test
    void aSignBehindWhiteSpaceIsNeutralisedInTheFileToo() {
        byte[] file = CsvWriter.toBytes(List.of(List.of(" =1+1", "＝1", " plain")));

        assertThat(text(file)).isEqualTo("\"' =1+1\",\"'＝1\",\" plain\"\r\n");
    }

    // ---- the file ----

    @Test
    void theFileStartsWithTheUtf8ByteOrderMark() {
        byte[] file = CsvWriter.toBytes(List.of(List.of("a")));

        assertThat(Arrays.copyOf(file, 3)).containsExactly(0xEF, 0xBB, 0xBF);
    }

    @Test
    void everyLineEndsWithCrLfAndCellsAreSeparatedByCommas() {
        byte[] file = CsvWriter.toBytes(List.of(List.of("section", "label", "value"), List.of("Status", "Open", "8")));

        assertThat(text(file)).isEqualTo("\"section\",\"label\",\"value\"\r\n\"Status\",\"Open\",\"8\"\r\n");
    }

    @Test
    void everyCellOfTheFileGoesThroughTheSameRule() {
        byte[] file = CsvWriter.toBytes(List.of(Arrays.asList("=1+1", null, "a\"b", "-2")));

        assertThat(text(file)).isEqualTo("\"'=1+1\",\"\",\"a\"\"b\",\"'-2\"\r\n");
    }

    @Test
    void textOutsideAsciiIsWrittenAsUtf8() {
        byte[] file = CsvWriter.toBytes(List.of(List.of("Bilik Kuliah – 陈美玲")));

        assertThat(text(file)).isEqualTo("\"Bilik Kuliah – 陈美玲\"\r\n");
    }

    @Test
    void noRowsGiveAFileWithOnlyTheByteOrderMark() {
        assertThat(CsvWriter.toBytes(List.of())).hasSize(3);
    }
}
