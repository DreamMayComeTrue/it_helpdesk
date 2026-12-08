package com.rootcause.fixdesk.report;

import java.time.LocalDate;

/** How many of something happened on one day. Days with nothing are not returned by the database. */
public record DayCount(LocalDate day, long count) {
}
