package com.rootcause.fixdesk.common;

import org.springframework.beans.propertyeditors.StringTrimmerEditor;

/**
 * For textareas. A browser sends a line break as CR LF but counts it as one
 * character for {@code maxlength}, so text the browser allowed could still be
 * refused for its length. Every line break becomes a single LF here, and then
 * the text is trimmed as usual. Register it for the field in a controller's
 * {@code @InitBinder}, so it runs before validation.
 */
public final class MultilineTextEditor extends StringTrimmerEditor {

    /** @param emptyAsNull true when nothing typed should arrive as null and not as "" */
    public MultilineTextEditor(boolean emptyAsNull) {
        super(emptyAsNull);
    }

    @Override
    public void setAsText(String text) {
        super.setAsText(text == null ? null : text.replace("\r\n", "\n").replace('\r', '\n'));
    }
}
