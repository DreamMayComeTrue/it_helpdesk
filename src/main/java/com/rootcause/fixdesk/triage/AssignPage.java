package com.rootcause.fixdesk.triage;

import java.util.List;

/** What the assign page shows: the ticket and the technicians it can be assigned to. */
public record AssignPage(TriageTicketSummary ticket, List<TechnicianOption> technicians) {

    /** True when {@code technicianId} is one of the choices that were offered. */
    public boolean offers(long technicianId) {
        return technicians.stream().anyMatch(option -> option.id() == technicianId);
    }
}
