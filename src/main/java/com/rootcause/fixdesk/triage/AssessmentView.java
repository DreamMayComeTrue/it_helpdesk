package com.rootcause.fixdesk.triage;

import java.util.List;

/**
 * The assessment card on the ticket page, for staff.
 *
 * @param priority     PENDING while the ticket waits for its first assessment
 * @param score        the stored score, without aging; null while PENDING
 * @param source       AI, RULES or ADMIN; null while PENDING
 * @param reason       the reason of the newest decision, or null; show it as text only
 * @param unverified   a life-safety ticket whose text does not confirm the reporter's answer
 * @param decisions    the newest decisions first
 */
public record AssessmentView(String priority, Integer score, String source, String reason, String urgencyLevel,
                             boolean unverified, List<AiDecision> decisions) {

    public boolean pending() {
        return source == null;
    }
}
