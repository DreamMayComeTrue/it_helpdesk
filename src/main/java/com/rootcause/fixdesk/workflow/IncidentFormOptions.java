package com.rootcause.fixdesk.workflow;

import java.util.List;

import com.rootcause.fixdesk.ticket.Location;

/**
 * The choices on the new-incident form.
 *
 * @param locations  the locations that are not hidden
 * @param candidates the tickets this person could link
 */
public record IncidentFormOptions(List<Location> locations, List<LinkCandidate> candidates) {
}
