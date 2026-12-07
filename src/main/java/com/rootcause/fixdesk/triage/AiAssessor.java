package com.rootcause.fixdesk.triage;

import java.util.List;
import java.util.Optional;

/**
 * The place where a model can join the assessment. TriageService always works out
 * the rule-based result first and uses what comes back from here only on top of
 * it: the two-key rule, the floors and the cap still apply to it afterwards.
 *
 * <p>An implementation never writes to the database and never throws for a model
 * that is slow, away or wrong: it answers empty and the rules result is used.
 */
public interface AiAssessor {

    /**
     * @param openTickets other open tickets, for the duplicate check; empty unless
     *                    {@link #usesOpenTickets()} is true
     * @return an assessment with source AI that already passed validation, or empty
     */
    Optional<Assessment> assess(TriageInput in, List<OpenTicketRef> openTickets);

    /** False spares the query for the open tickets when the implementation never looks at them. */
    default boolean usesOpenTickets() {
        return true;
    }
}
