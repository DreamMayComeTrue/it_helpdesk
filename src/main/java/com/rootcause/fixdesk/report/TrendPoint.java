package com.rootcause.fixdesk.report;

import java.time.LocalDate;

/** One day of the trend: tickets reported and resolutions made on that day. */
public record TrendPoint(LocalDate day, long created, long resolved) {
}
