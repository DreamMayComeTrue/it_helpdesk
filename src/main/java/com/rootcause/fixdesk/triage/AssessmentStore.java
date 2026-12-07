package com.rootcause.fixdesk.triage;

/**
 * Writes one automatic assessment: the ticket, the ai_decisions row and the audit
 * row, in one transaction. Kept apart from TriageService so that nothing slow
 * (a model call) ever runs while a database transaction is open.
 */
public interface AssessmentStore {

    /**
     * @param before the ticket as it was read for this assessment
     * @param a      the final assessment, after the urgency floors and the cap
     * @param u      the final urgency, never lower than the one the ticket had
     * @param capped true when a model's priority was limited to one level above the rules
     * @return false when the ticket was finished, cancelled or overridden by an admin in the
     *         meantime: then nothing at all was written
     */
    boolean save(TriageInput before, Assessment a, UrgencyResult u, boolean capped);

    /**
     * For a ticket whose priority an admin set: writes the urgency and the two answers,
     * and the audit row, in one transaction. The priority, its score and its source are
     * not touched, and no ai_decisions row is written: the decision about the priority
     * stays the admin's.
     *
     * @param before         the ticket as it was read for this assessment
     * @param u              the final urgency, never lower than the one the ticket had
     * @param dangerNow      what the rules made of the text
     * @param soleAccessLost what the rules made of the text and the location
     * @return false when the ticket was finished or cancelled in the meantime: then nothing
     *         at all was written
     */
    boolean saveUrgencyOnly(TriageInput before, UrgencyResult u, boolean dangerNow, boolean soleAccessLost);
}
