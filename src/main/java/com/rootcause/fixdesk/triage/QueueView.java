package com.rootcause.fixdesk.triage;

import java.util.List;

/**
 * The queue page for one viewer.
 *
 * @param waiting    OPEN tickets, in the order they should be taken
 * @param inProgress tickets being worked on
 * @param ranked     false when so few tickets wait that they are shown in arrival order
 * @param admin      the viewer may override a priority and assign a ticket
 */
public record QueueView(List<QueueRow> waiting, List<QueueRow> inProgress, boolean ranked, boolean admin) {
}
