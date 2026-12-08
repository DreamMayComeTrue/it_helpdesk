package com.rootcause.fixdesk.report;

import java.time.LocalDateTime;

/**
 * One line of the ticket list export. The reporter, the description and the
 * resolution note are left out: the file leaves FixDesk, so it carries as little
 * about people as a list of tickets needs.
 */
public record TicketExportRow(long id, LocalDateTime createdAt, String title, String category, String building,
                              String location, String status, String priority, String prioritySource,
                              String urgencyLevel, String assignee, LocalDateTime closedAt, Integer rating) {
}
