package com.rootcause.fixdesk.workflow;

import java.time.LocalDateTime;

/**
 * An OPEN or IN_PROGRESS ticket that belongs to no incident yet, as the database
 * has it. Internal to the service layer, which decides what each viewer may see:
 * the tickets offered for linking and the incident suggestions come from these rows.
 */
public record UnlinkedTicket(long id, String title, String status, Long assigneeId, long locationId,
                             long categoryId, LocalDateTime createdAt, String locationName, String building,
                             String categoryName) {

    public String locationLabel() {
        return building + " - " + locationName;
    }
}
