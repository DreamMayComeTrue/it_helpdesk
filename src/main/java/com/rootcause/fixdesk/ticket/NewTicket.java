package com.rootcause.fixdesk.ticket;

/**
 * The values of a ticket about to be inserted. Status and priority are not here:
 * a new ticket is always OPEN and PENDING, written as SQL literals.
 */
public record NewTicket(String title, String description, long categoryId, long locationId, long reporterId,
                        boolean formInDanger, boolean formHasAlternative) {
}
