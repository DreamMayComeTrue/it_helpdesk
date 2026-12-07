package com.rootcause.fixdesk.workflow;

/**
 * What "Resolve all" did.
 *
 * @param resolved         the linked tickets that are RESOLVED now
 * @param skipped          the linked tickets still OPEN or IN_PROGRESS, because the actor may not work on them
 * @param incidentResolved true when this call set the incident to RESOLVED; false when a linked
 *                         ticket was still OPEN or IN_PROGRESS at that moment
 */
public record IncidentResolveResult(int resolved, int skipped, boolean incidentResolved) {
}
