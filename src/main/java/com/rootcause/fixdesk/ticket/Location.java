package com.rootcause.fixdesk.ticket;

/** One row of the locations table: a room or facility a ticket can be about. */
public record Location(long id, String name, String building, boolean critical, String criticalNote,
                       boolean hidden) {
}
