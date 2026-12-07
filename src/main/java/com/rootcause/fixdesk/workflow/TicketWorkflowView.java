package com.rootcause.fixdesk.workflow;

import java.util.List;

/**
 * What Module 4 shows on the ticket page, built by StatusService after the access
 * check. Each "can" flag is decided for the person looking at the page; the service
 * checks the same rule again when the form is posted.
 *
 * @param resolutionNote  the note of the fix, present only while the ticket is RESOLVED or CLOSED
 * @param ratingComment   the comment that came with the rating, or null
 * @param incidentOrNull  the incident the ticket is linked to, or null
 */
public record TicketWorkflowView(long ticketId, String status, boolean canStart, boolean canResolve,
                                 boolean canClose, boolean canConfirm, boolean canReopen, boolean canRate,
                                 Integer rating, String ratingComment, String resolutionNote,
                                 List<StatusHistoryEntry> timeline, IncidentBadge incidentOrNull) {

    /** True when the ticket belongs to an incident that staff are still working on. */
    public boolean knownIssue() {
        return incidentOrNull != null && incidentOrNull.open();
    }
}
