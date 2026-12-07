package com.rootcause.fixdesk.triage;

import java.util.List;

/**
 * ai_decisions is append-only: a row is added for every automatic assessment
 * that was stored and for every admin override, and no row is ever changed.
 */
public interface AiDecisionDao {

    /**
     * @param reason         cut to 200 characters, the size of the column
     * @param dangerNow      may be null for an override of a ticket that was never assessed
     * @param soleAccessLost may be null, as above
     * @param source         AI, RULES or ADMIN
     * @param model          cut to 60 characters; null for the rules and for an admin
     */
    void insert(long ticketId, String priority, int score, String reason, Boolean dangerNow, Boolean soleAccessLost,
                String source, String model);

    /** The newest decisions of a ticket first. */
    List<AiDecision> findByTicket(long ticketId, int limit);
}
