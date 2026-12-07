package com.rootcause.fixdesk.triage;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The priority an admin sets by hand and the reason for it. The ticket comes from
 * the URL and the admin from the session. The reason is kept in ai_decisions.reason.
 */
public class OverrideForm {

    public static final String PRIORITY_REQUIRED = "Choose a priority.";
    public static final String PRIORITY_UNKNOWN = "Choose a priority from the list.";
    public static final String REASON_REQUIRED = "Give a reason for the override.";
    public static final String REASON_LENGTH = "Use 5 to 200 characters.";

    @NotNull(message = PRIORITY_REQUIRED)
    @Pattern(regexp = "LOW|MEDIUM|HIGH|CRITICAL", message = PRIORITY_UNKNOWN)
    private String priority;

    @NotNull(message = REASON_REQUIRED)
    @Size(min = 5, max = 200, message = REASON_LENGTH)
    private String reason;

    public String getPriority() {
        return priority;
    }

    public void setPriority(String priority) {
        this.priority = priority;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
