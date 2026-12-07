package com.rootcause.fixdesk.user;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.common.Role;

/** One row of the admin's user list. It carries no hash. */
public record UserSummary(long id, String name, String email, Role role, boolean active, String dutyStatus,
                          LocalDateTime createdAt) {

    public String dutyLabel() {
        return DutyStatus.labelOf(dutyStatus);
    }
}
