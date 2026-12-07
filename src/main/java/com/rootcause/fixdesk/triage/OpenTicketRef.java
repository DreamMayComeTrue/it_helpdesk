package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

/**
 * An open ticket as the duplicate check sees it: enough to compare, and nothing
 * about the people involved.
 */
public record OpenTicketRef(long id, String title, LocalDateTime createdAt, String categoryName,
                            String locationName, String building) {
}
