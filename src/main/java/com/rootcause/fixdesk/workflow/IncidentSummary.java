package com.rootcause.fixdesk.workflow;

import java.time.LocalDateTime;

/**
 * One row of the incidents list.
 *
 * @param ticketCount every linked ticket
 * @param activeCount the linked tickets that are still OPEN or IN_PROGRESS
 */
public record IncidentSummary(long id, String title, String status, LocalDateTime createdAt,
                              LocalDateTime resolvedAt, String locationName, String building,
                              String createdByName, int ticketCount, int activeCount) {

    public boolean open() {
        return Incident.OPEN.equals(status);
    }

    /** "Block A - Computer Lab 2", or null when the incident has no location. */
    public String locationLabel() {
        return locationName == null ? null : building + " - " + locationName;
    }
}
