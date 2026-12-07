package com.rootcause.fixdesk.common;

import java.util.Map;

import org.springframework.beans.PropertyAccessException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.DefaultBindingErrorProcessor;
import org.springframework.validation.FieldError;

/**
 * For dropdowns, radios and checkboxes. When such a field arrives with a value
 * that cannot be converted (only possible by tampering), the page shows the
 * field's normal message, never the conversion error with its class names.
 * Register it in a controller's {@code @InitBinder} with the messages by field name.
 */
public final class ChoiceErrorProcessor extends DefaultBindingErrorProcessor {

    private final Map<String, String> messagesByField;

    public ChoiceErrorProcessor(Map<String, String> messagesByField) {
        this.messagesByField = Map.copyOf(messagesByField);
    }

    @Override
    public void processPropertyAccessException(PropertyAccessException ex, BindingResult result) {
        String field = ex.getPropertyName();
        String message = field == null ? null : messagesByField.get(field);
        if (message == null) {
            super.processPropertyAccessException(ex, result);
            return;
        }
        // No rejected value: the page falls back to "nothing chosen" instead of echoing the input.
        result.addError(new FieldError(result.getObjectName(), field, null, true,
                new String[] {"typeMismatch"}, null, message));
    }
}
