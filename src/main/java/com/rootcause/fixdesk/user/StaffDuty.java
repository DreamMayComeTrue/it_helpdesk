package com.rootcause.fixdesk.user;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.common.Role;

/** One staff member's duty status, for the duty page. {@code dutyUpdatedAt} is null until it is first set. */
public record StaffDuty(long id, String name, Role role, String dutyStatus, LocalDateTime dutyUpdatedAt) {

    public String dutyLabel() {
        return DutyStatus.labelOf(dutyStatus);
    }
}
