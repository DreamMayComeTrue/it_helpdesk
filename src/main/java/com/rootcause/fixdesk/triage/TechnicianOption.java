package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.user.DutyStatus;

/** One choice in the "assign to" list: a technician who can take the ticket, with their current load. */
public record TechnicianOption(long id, String name, String dutyStatus, int openAssigned, int inProgress) {

    /** The line shown in the list, for example "Farid Rahman (On duty, 1 open, 0 in progress)". */
    public String label() {
        return name + " (" + DutyStatus.labelOf(dutyStatus) + ", " + openAssigned + " open, " + inProgress
                + " in progress)";
    }
}
