package com.rootcause.fixdesk.workflow;

/** The incident a ticket is linked to, as much of it as the ticket page shows. */
public record IncidentBadge(long id, String title, String status) {

    /** True while staff are still working on the incident. */
    public boolean open() {
        return Incident.OPEN.equals(status);
    }
}
