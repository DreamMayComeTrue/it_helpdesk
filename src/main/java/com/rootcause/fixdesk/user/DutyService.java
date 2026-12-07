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

    // ---- changes that follow from ticket work (Module 4). Internal: never mapped to a URL, so no role check. ----

    /**
     * Work on a ticket started or started again: the staff member goes from ON_DUTY
     * to BUSY. Any other status (OFF_DUTY, ON_LEAVE, already BUSY) is left as it is.
     *
     * @param actorId  who caused the change, or null for the system
     * @param ticketId the ticket the work is on, recorded in the audit detail
     * @return true when the status changed (audited); false when it was not ON_DUTY
     */
    boolean markBusyForWork(long staffId, Long actorId, long ticketId, String ip);

    /**
     * The staff member's last ticket in progress was resolved or cancelled: BUSY goes
     * back to ON_DUTY. The caller has checked that no IN_PROGRESS ticket is left.
     *
     * @return true when the status changed (audited); false when it was not BUSY
     */
    boolean releaseAfterWork(long staffId, Long actorId, long ticketId, String ip);
}
