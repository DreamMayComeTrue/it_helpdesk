package com.rootcause.fixdesk.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The form editor for text a person must be able to read: Unicode white space at the ends is nothing typed. */
class UnicodeTrimmerEditorTest {

    private static Object bound(boolean multiline, String typed) {
        UnicodeTrimmerEditor editor = new UnicodeTrimmerEditor(multiline);
        editor.setAsText(typed);
        return editor.getValue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", "\u00A0", "\u3000", "\u200B", "\uFEFF", "\u00A0\u3000\u200B", " \u00A0 "})
    void textThatHoldsNothingVisibleArrivesAsNullOnEitherKindOfField(String typed) {
        assertThat(bound(false, typed)).isNull();
        assertThat(bound(true, typed)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\r\n", "\r\n\r\n", "\r", "\n", "\u00A0\r\n\u200B"})
    void lineBreaksAndSpacesAloneArriveAsNull(String typed) {
        assertThat(bound(true, typed)).isNull();
        assertThat(bound(false, typed)).isNull();
    }

    @Test
    void nothingSentArrivesAsNull() {
        assertThat(bound(false, null)).isNull();
        assertThat(bound(true, null)).isNull();
    }

    @Test
    void theEndsAreCutAndTheInsideIsKept() {
        assertThat(bound(false, "  Reset your password  ")).isEqualTo("Reset your password");
        assertThat(bound(false, "\u00A0Reset\u00A0your password\u3000")).isEqualTo("Reset\u00A0your password");
        assertThat(bound(true, "\u200BStill dark.\u00A0")).isEqualTo("Still dark.");
    }

    @Test
    void aTextareaCountsEveryLineBreakAsOneCharacterAsTheBrowserDoes() {
        assertThat(bound(true, "First line.\r\nSecond line.\rThird line.\n")).isEqualTo(
                "First line.\nSecond line.\nThird line.");
        // 1000 lines of one character: 1999 characters for the browser, 2998 as it was sent.
        assertThat((String) bound(true, "a\r\n".repeat(999) + "a")).hasSize(1999);
    }

    @Test
    void aSingleLineFieldKeepsACarriageReturnInsideItAsItCame() {
        assertThat(bound(false, "one\r\ntwo")).isEqualTo("one\r\ntwo");
    }
}
