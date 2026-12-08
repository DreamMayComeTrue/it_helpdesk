package com.rootcause.fixdesk.common;

import org.springframework.beans.propertyeditors.StringTrimmerEditor;

/**
 * For text a person must be able to read (a comment, an article). It trims like
 * StringTrimmerEditor, but with white space as Unicode knows it: no-break,
 * ideographic and zero-width spaces at the ends are removed too, so text made
 * of nothing else arrives as null and the field's "required" message is shown.
 * Register it in a controller's {@code @InitBinder}, so it runs before validation.
 */
public final class UnicodeTrimmerEditor extends StringTrimmerEditor {

    private final boolean multiline;

    /**
     * @param multiline true for a textarea: every line break becomes a single LF first, as
     *                  MultilineTextEditor does, so the length is counted as the browser counts it
     */
    public UnicodeTrimmerEditor(boolean multiline) {
        super(true);
        this.multiline = multiline;
    }

    @Override
    public void setAsText(String text) {
        if (text == null) {
            super.setAsText(null);
            return;
        }
        String value = multiline ? text.replace("\r\n", "\n").replace('\r', '\n') : text;
        super.setAsText(UnicodeText.strip(value));
    }
}
