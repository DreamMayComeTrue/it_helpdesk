package com.rootcause.fixdesk.workflow;

import java.time.LocalDateTime;

/**
 * One row of the incidents table with the names it joins to: several tickets
 * about the same fault, handled together.
 *
 * @param locationId   null when the incident is not tied to one location
 * @param locationName null together with {@code building} when there is no location
 */
public record Incident(long id, String title, Long locationId, String status, long createdBy,
                       LocalDateTime createdAt, LocalDateTime resolvedAt, String locationName,
                       String building, String createdByName) {

    public static final String OPEN = "OPEN";
    public static final String RESOLVED = "RESOLVED";

    public boolean open() {
        return OPEN.equals(status);
    }

    /** "Block A - Computer Lab 2", or null when the incident has no location. */
    public String locationLabel() {
        return locationName == null ? null : building + " - " + locationName;
    }
}
