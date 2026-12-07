package com.rootcause.fixdesk.user;

import jakarta.validation.constraints.NotNull;

/** The chosen duty status. There is no reason field: why someone is on leave is never stored. */
public class DutyForm {

    static final String STATUS_REQUIRED = "Choose a duty status.";

    @NotNull(message = STATUS_REQUIRED)
    private DutyStatus status;

    public DutyStatus getStatus() {
        return status;
    }

    public void setStatus(DutyStatus status) {
        this.status = status;
    }
}
