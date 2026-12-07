package com.rootcause.fixdesk.user;

/**
 * The values of users.duty_status. The escalation ladder contacts ON_DUTY first,
 * then BUSY, and never OFF_DUTY or ON_LEAVE. Only the status is stored: there is
 * no reason field, on purpose.
 */
public enum DutyStatus {

    ON_DUTY("On duty"),
    BUSY("Busy"),
    OFF_DUTY("Off duty"),
    ON_LEAVE("On leave");

    private final String label;

    DutyStatus(String label) {
        this.label = label;
    }

    /** The text shown to people. */
    public String label() {
        return label;
    }

    /** Label for a value read from the database; an unknown value is shown as it is. */
    public static String labelOf(String status) {
        for (DutyStatus known : values()) {
            if (known.name().equals(status)) {
                return known.label;
            }
        }
        return status;
    }
}
