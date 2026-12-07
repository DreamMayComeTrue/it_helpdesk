package com.rootcause.fixdesk.user;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * Duty status of staff (Module 1). The escalation ladder reads it to decide whom to
 * contact. Only the status is stored, never a reason.
 */
public interface DutyService {

    /**
     * The actor's own duty status.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not staff
     */
    StaffDuty own(SessionUser actor);

    /**
     * Every active technician and admin, by name.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not an admin
     */
    List<StaffDuty> allActiveStaff(SessionUser actor);

    /**
     * The actor sets their own status.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException when the actor is not an active staff member
     */
    void setOwn(SessionUser actor, DutyStatus status, String ip);

    /**
     * An admin sets the status of any active staff member.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not an admin
     * @throws com.rootcause.fixdesk.common.NotFoundException  when the target is not an active staff member
     */
    void setFor(SessionUser actor, long targetUserId, DutyStatus status, String ip);
}
