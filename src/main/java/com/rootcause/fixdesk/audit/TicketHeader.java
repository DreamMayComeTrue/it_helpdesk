package com.rootcause.fixdesk.audit;

import java.time.LocalDateTime;

/** The few fields of a ticket shown above its audit history. The title is text a person typed: th:text only. */
public record TicketHeader(long id, String title, String status, String priority, LocalDateTime createdAt) {
}
