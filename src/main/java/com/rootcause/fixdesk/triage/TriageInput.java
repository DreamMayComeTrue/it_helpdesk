package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

/**
 * Everything an assessment reads about one ticket, loaded in one query. The title,
 * the description and the names are data: they are matched against keywords and
 * never decide which SQL runs, which ticket is changed or who may do what.
 *
 * @param priority                PENDING before the first assessment
 * @param prioritySource          null before the first assessment
 * @param formInDanger            the reporter's answer to "is anyone in danger right now?"
 * @param formHasAlternative      the reporter's answer to "is there another way?"
 * @param activeReportsAtLocation OPEN and IN_PROGRESS tickets at the same location, this one included
 */
public record TriageInput(long ticketId, String title, String description, String status, String priority,
                          String prioritySource, String urgencyLevel, boolean formInDanger,
                          boolean formHasAlternative, LocalDateTime createdAt, String categoryName,
                          int categoryWeight, String locationName, String building, boolean locationCritical,
                          String reporterRole, int activeReportsAtLocation) {
}
