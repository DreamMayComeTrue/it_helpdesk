package com.rootcause.fixdesk.audit;

import java.util.List;

/**
 * The audit history of one ticket: its audit rows, the decisions about its
 * priority, its escalations and the actions that were proposed for it, each
 * oldest first. The status changes are on the ticket page and are not repeated.
 */
public record TicketHistoryView(TicketHeader ticket, List<AuditRow> audit, List<DecisionRow> decisions,
                                List<EscalationRow> escalations, List<AiActionRow> aiActions) {
}
