package com.rootcause.fixdesk.workflow;

import java.util.List;

/**
 * The incident page.
 *
 * @param tickets    the linked tickets, oldest first
 * @param candidates the tickets this person could link now; empty once the incident is resolved
 */
public record IncidentDetail(Incident incident, List<LinkedTicketRow> tickets, List<LinkCandidate> candidates) {
}
