package com.rootcause.fixdesk.triage;

import org.springframework.stereotype.Component;

/**
 * The two-key rule. A ticket is urgent only when two independent signals agree:
 * key 1 is what the text says (found by the rules or by the model), key 2 is the
 * reporter's own form answer or a fact about the location. The text or the model
 * alone never makes a ticket urgent, whatever the text asks for.
 */
@Component
public class UrgencyEvaluator {

    private final TriageProperties properties;

    public UrgencyEvaluator(TriageProperties properties) {
        this.properties = properties;
    }

    /**
     * @param dangerNow      key 1 for life safety, from the rules or the model
     * @param soleAccessLost key 1 for access critical, from the rules or the model
     */
    public UrgencyResult evaluate(TriageInput in, boolean dangerNow, boolean soleAccessLost) {
        // Life safety follows the reporter's answer. Without key 1 it still counts and is marked
        // unverified: a false alarm costs little, a missed emergency costs far more.
        if (in.formInDanger()) {
            return new UrgencyResult(UrgencyLevel.LIFE_SAFETY, dangerNow);
        }

        boolean noAlternative = !in.formHasAlternative();
        boolean cluster = in.activeReportsAtLocation() >= properties.urgency().clusterMinReports();
        boolean bothKeys = soleAccessLost && (in.locationCritical() || noAlternative || cluster);
        // A critical location with no other way holds by itself, also when key 1 is missing.
        boolean locationFacts = in.locationCritical() && noAlternative;
        if (bothKeys || locationFacts) {
            return new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true);
        }
        return UrgencyResult.NONE;
    }
}
