package com.rootcause.fixdesk.triage;

import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * The queue and what an admin does from it: override a priority, assign a
 * ticket, look at the workload. Every method checks the role itself; RoleGuard
 * is only the first lock.
 */
public interface QueueService {

    /**
     * Staff only. A technician gets the OPEN tickets nobody is assigned to, their own
     * OPEN tickets and their own tickets in progress; an admin gets all of them.
     */
    QueueView queue(SessionUser viewer);

    /** Admin only. The ticket must be OPEN or IN_PROGRESS, otherwise TicketStateException. */
    OverridePage overridePage(SessionUser actor, long ticketId, String ip);

    /**
     * Admin only. Sets the priority with source ADMIN and adds a decision row with the
     * reason. An automatic assessment never changes the ticket's priority afterwards.
     *
     * @param reason 5 to 200 characters
     */
    void override(SessionUser actor, long ticketId, Priority priority, String reason, String ip);

    /** Admin only. The ticket must be OPEN, otherwise TicketStateException. */
    AssignPage assignPage(SessionUser actor, long ticketId, String ip);

    /**
     * Admin only. Assigns an OPEN ticket to an active technician who is ON_DUTY or BUSY.
     * The ticket stays OPEN: the technician starts it.
     *
     * @throws IllegalArgumentException when the person is not such a technician
     */
    void assign(SessionUser actor, long ticketId, long technicianId, String ip);

    /** Admin only. Every active technician with their ticket counts. */
    List<TechnicianWorkload> workload(SessionUser actor);

    /**
     * The assessment card of the ticket page. Empty for a viewer who is not staff;
     * a staff member who may not view the ticket is refused.
     */
    Optional<AssessmentView> assessmentFor(SessionUser viewer, long ticketId, String ip);
}
