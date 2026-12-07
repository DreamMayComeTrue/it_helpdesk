package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.user.DutyStatus;

/**
 * How much one active technician has on their plate.
 *
 * @param openAssigned         OPEN tickets assigned to them and not started yet
 * @param inProgress           tickets they are working on
 * @param awaitingConfirmation RESOLVED tickets the reporter has not confirmed yet
 */
public record TechnicianWorkload(long id, String name, String dutyStatus, int openAssigned, int inProgress,
                                 int awaitingConfirmation) {

    /** The duty status as people read it, for example "On duty". */
    public String dutyLabel() {
        return DutyStatus.labelOf(dutyStatus);
    }
}
