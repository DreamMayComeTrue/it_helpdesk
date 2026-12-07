package com.rootcause.fixdesk.workflow;

import java.util.ArrayList;
import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A new incident: a title, an optional location and, when the form was opened from
 * a suggestion, the tickets to link. Who created it comes from the session and the
 * status is always OPEN: neither is ever taken from a request.
 */
public class IncidentForm {

    public static final String TITLE_REQUIRED = "Enter a title.";
    public static final String TITLE_LENGTH = "Use 5 to 150 characters.";
    public static final String LOCATION_UNKNOWN = "Choose a location from the list.";
    public static final String TICKETS_UNKNOWN = "Choose tickets from the list.";
    public static final String TOO_MANY_TICKETS = "Link at most 50 tickets at once.";

    @NotNull(message = TITLE_REQUIRED)
    @Size(min = 5, max = 150, message = TITLE_LENGTH)
    private String title;

    /** Optional: an incident does not have to be tied to one location. */
    private Long locationId;

    @Size(max = 50, message = TOO_MANY_TICKETS)
    private List<Long> ticketIds = new ArrayList<>();

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Long getLocationId() {
        return locationId;
    }

    public void setLocationId(Long locationId) {
        this.locationId = locationId;
    }

    public List<Long> getTicketIds() {
        return ticketIds;
    }

    /** Never null, so the page and the service can always walk the list. */
    public void setTicketIds(List<Long> ticketIds) {
        this.ticketIds = ticketIds == null ? new ArrayList<>() : ticketIds;
    }
}
