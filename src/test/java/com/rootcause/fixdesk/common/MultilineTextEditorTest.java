package com.rootcause.fixdesk.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MultilineTextEditorTest {

    private static Object bound(boolean emptyAsNull, String posted) {
        MultilineTextEditor editor = new MultilineTextEditor(emptyAsNull);
        editor.setAsText(posted);
        return editor.getValue();
    }

    @Test
    void everyKindOfLineBreakBecomesOneLineFeed() {
        assertThat(bound(true, "one\r\ntwo\rthree\nfour")).isEqualTo("one\ntwo\nthree\nfour");
        assertThat(bound(true, "one\r\n\r\ntwo")).as("an empty line stays an empty line").isEqualTo("one\n\ntwo");
        assertThat(bound(true, "one\n\rtwo")).as("two separate breaks stay two").isEqualTo("one\n\ntwo");
    }

    @Test
    void aLineBreakCountsAsOneCharacterAsItDoesInTheBrowser() {
        String posted = "ab\r\ncd\r\nef";

        assertThat(posted).hasSize(10);
        assertThat((String) bound(true, posted)).hasSize(8);
    }

    @Test
    void theTextIsTrimmedAfterTheLineBreaksAreNormalised() {
        assertThat(bound(true, "  \r\n first line\r\nsecond line \r\n ")).isEqualTo("first line\nsecond line");
    }

    @Test
    void nothingTypedIsNullOrEmptyAsAsked() {
        assertThat(bound(true, " \r\n \r ")).isNull();
        assertThat(bound(true, "")).isNull();
        assertThat(bound(true, null)).isNull();
        assertThat(bound(false, " \r\n ")).isEqualTo("");
        assertThat(bound(false, null)).isNull();
    }

    @Test
    void textWithoutLineBreaksIsOnlyTrimmed() {
        assertThat(bound(true, "  Fixed it myself.  ")).isEqualTo("Fixed it myself.");
    }
}
