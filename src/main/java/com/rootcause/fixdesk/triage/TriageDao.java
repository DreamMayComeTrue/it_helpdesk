package com.rootcause.fixdesk.triage;

import java.util.List;
import java.util.Optional;

/**
 * What Module 3 reads and writes on tickets: the assessment, the admin override,
 * the assignment and the queue. Every UPDATE names in its WHERE clause the state
 * the ticket must still be in and returns the number of rows matched: 0 means
 * the ticket changed in the meantime and nothing was written.
 */
public interface TriageDao {

    // ---- assessment ----

    /** Everything an assessment reads about one ticket. */
    Optional<TriageInput> findForAssessment(long ticketId);

    /** The newest open tickets other than {@code excludeId}, for the duplicate check of the model. */
    List<OpenTicketRef> findOpenForDuplicateCheck(long excludeId, int limit);

    /** OPEN and IN_PROGRESS tickets that still have priority PENDING, oldest first. */
    List<Long> findPendingIds(int limit);

    /**
     * Stores an automatic assessment. Matches only a ticket that is still OPEN or
     * IN_PROGRESS and whose priority was not set by an admin.
     */
    int applyAssessment(long ticketId, String priority, int score, String source, boolean dangerNow,
                        boolean soleAccessLost, String urgencyLevel);

    /**
     * Stores the urgency and the two answers of a ticket whose priority an admin set.
     * The priority, its score and its source are left as they are. Matches only a
     * ticket that is still OPEN or IN_PROGRESS.
     */
    int applyUrgencyOnly(long ticketId, String urgencyLevel, boolean dangerNow, boolean soleAccessLost);

    /** The danger_now and sole_access_lost of a ticket; empty when the ticket does not exist. */
    Optional<UrgencyFlags> findUrgencyFlags(long ticketId);

    // ---- override and assignment (admin) ----

    /** Sets the priority with source ADMIN. Matches only a ticket that is still OPEN or IN_PROGRESS. */
    int applyOverride(long ticketId, String priority, int score);

    /**
     * Assigns an OPEN ticket. The same statement checks that the person is an active
     * technician who is ON_DUTY or BUSY, so nobody else can ever be assigned.
     */
    int assign(long ticketId, long technicianId);

    /** Active technicians who are ON_DUTY or BUSY, on duty first, then by name. */
    List<AssignableTechnician> assignableTechnicians();

    /** Every active technician with their ticket counts, by name. */
    List<TechnicianWorkload> workload();

    // ---- the queue ----

    /** OPEN tickets that nobody is assigned to, and OPEN tickets assigned to this technician. */
    List<QueueRowData> waitingForTechnician(long technicianId);

    /** Every OPEN ticket. */
    List<QueueRowData> waitingAll();

    /** The tickets this technician is working on. */
    List<QueueRowData> inProgressFor(long technicianId);

    /** Every ticket in progress. */
    List<QueueRowData> inProgressAll();
}
