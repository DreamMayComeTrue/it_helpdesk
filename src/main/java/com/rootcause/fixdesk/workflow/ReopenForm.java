package com.rootcause.fixdesk.workflow;

import java.io.Serializable;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Why the reporter says the problem is not fixed. Kept in ticket_status_history.note.
 * Serializable because it travels in a flash attribute when it has errors.
 */
public class ReopenForm implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final String REASON_REQUIRED = "Tell us why the problem is not fixed.";
    public static final String REASON_LENGTH = "Use 5 to 500 characters.";

    @NotNull(message = REASON_REQUIRED)
    @Size(min = 5, max = 500, message = REASON_LENGTH)
    private String reason;

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
