package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

/**
 * One ticket of the queue as the database returns it, before it is ranked.
 *
 * @param priority       PENDING while the ticket waits for its first assessment
 * @param priorityScore  null while PENDING
 * @param prioritySource AI, RULES or ADMIN; null while PENDING
 * @param dangerNow      null while PENDING
 * @param reason         the reason of the newest decision, or null when there is none yet
 */
public record QueueRowData(long id, String title, String status, String priority, Integer priorityScore,
                           String prioritySource, String urgencyLevel, boolean formInDanger, Boolean dangerNow,
                           LocalDateTime createdAt, Long assigneeId, Long incidentId, String categoryName,
                           String locationName, String building, String assigneeName, String reason) {

    public String locationLabel() {
        return building + " - " + locationName;
    }
}
