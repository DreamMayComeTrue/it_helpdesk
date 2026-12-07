package com.rootcause.fixdesk.triage;

/**
 * The automatic assessment of tickets. It runs in the background, after a ticket
 * was reported or edited and in a regular sweep, never while a page waits.
 */
public interface TriageService {

    /**
     * Assesses one ticket and stores the result. Never throws: when anything fails
     * the ticket keeps the priority it had and the next sweep tries again.
     *
     * <p>A ticket whose priority an admin set keeps that priority; only its urgency is
     * worked out again. A call that arrives while the same ticket is being assessed
     * returns at once, and the running assessment runs once more when it is done.
     */
    void assess(long ticketId);

    /**
     * Assesses the tickets that still wait for their first assessment, oldest
     * first, at most {@code triage.sweep.batch-size} of them. Never throws.
     *
     * @return how many assessments were stored
     */
    int assessPending();
}
