package com.rootcause.fixdesk.triage;

import java.util.List;

/**
 * What the override page shows: the ticket and its newest decisions, so the
 * admin sees what the assessment said before changing it.
 */
public record OverridePage(TriageTicketSummary ticket, List<AiDecision> decisions) {
}
