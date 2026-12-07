package com.rootcause.fixdesk.triage;

/** An active technician who is ON_DUTY or BUSY: the only people a ticket can be assigned to. */
public record AssignableTechnician(long id, String name, String dutyStatus) {
}
