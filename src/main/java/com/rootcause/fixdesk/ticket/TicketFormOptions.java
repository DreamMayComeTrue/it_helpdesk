package com.rootcause.fixdesk.ticket;

import java.util.List;

/** What the new and edit forms offer: the dropdown choices and the campus security number. */
public record TicketFormOptions(List<Category> categories, List<Location> locations,
                                String campusSecurityPhone) {
}
