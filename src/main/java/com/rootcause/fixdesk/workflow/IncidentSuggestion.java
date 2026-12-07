package com.rootcause.fixdesk.workflow;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Tickets that look like one fault: the same location, the same category and
 * reported close in time. A suggestion only: nothing is linked until a staff
 * member creates the incident.
 *
 * @param locationId the location the tickets share, offered as the incident's location
 * @param ticketIds  oldest first
 * @param first      when the oldest of them was reported
 * @param last       when the newest of them was reported
 */
public record IncidentSuggestion(long locationId, String locationLabel, String categoryName, List<Long> ticketIds,
                                 LocalDateTime first, LocalDateTime last) {

    /** incidents.title is VARCHAR(150). */
    private static final int TITLE_MAX = 150;

    /** The title offered on the form, where it can still be changed: "Network at Block A - Computer Lab 2". */
    public String suggestedTitle() {
        String title = categoryName + " at " + locationLabel;
        return title.length() <= TITLE_MAX ? title : title.substring(0, TITLE_MAX);
    }
}
