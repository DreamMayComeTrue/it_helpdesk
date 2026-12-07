package com.rootcause.fixdesk.user;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.common.Role;

/**
 * What the profile page shows about the logged-in user. No hash ever leaves the
 * DAO: the voice PIN is reduced to "set or not".
 */
public record ProfileView(long id, String name, String email, Role role, String dutyStatus,
                          boolean hasVoicePin, LocalDateTime createdAt) {

    public String dutyLabel() {
        return DutyStatus.labelOf(dutyStatus);
    }
}
