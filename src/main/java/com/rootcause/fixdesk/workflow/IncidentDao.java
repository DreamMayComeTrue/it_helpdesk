package com.rootcause.fixdesk.workflow;

import java.util.List;
import java.util.Optional;

/**
 * Incidents and the tickets linked to them (Module 4). An incident is never
 * deleted; a ticket is linked by setting tickets.incident_id and detached by
 * clearing it. The UPDATEs are guarded and return the number of rows matched.
 */
public interface IncidentDao {

    /**
     * Inserts an OPEN incident and returns the new id.
     *
     * @param locationIdOrNull null when the incident is not tied to one location
     */
    long insert(String title, Long locationIdOrNull, long createdBy);

    Optional<Incident> findById(long id);

    /** Every incident with its ticket counts: open ones first, then newest first. */
    List<IncidentSummary> findAll();

    /** The tickets linked to one incident, oldest first. */
    List<LinkedTicket> findTickets(long incidentId);

    /** Every OPEN or IN_PROGRESS ticket that belongs to no incident, oldest first. */
    List<UnlinkedTicket> findUnlinkedActive();

    /**
     * Links a ticket. Matches only while the ticket is OPEN or IN_PROGRESS and
     * belongs to no incident, and the incident is still OPEN.
     *
     * @return rows matched: 0 means one of those three changed in the meantime
     */
    int link(long ticketId, long incidentId);

    /**
     * Detaches a ticket. Matches only while the ticket is linked to this incident
     * and the incident is still OPEN. The ticket keeps its status and its history.
     *
     * @return rows matched: 0 means one of those two changed in the meantime
     */
    int detach(long ticketId, long incidentId);

    /** How many linked tickets are still OPEN or IN_PROGRESS. Never what decides a change: markResolved checks for itself. */
    int countActiveTickets(long incidentId);

    /**
     * OPEN to RESOLVED; sets resolved_at. Matches only while the incident is OPEN and
     * no linked ticket is OPEN or IN_PROGRESS, both checked by the one statement.
     *
     * @return rows matched: 0 means the incident stays as it is
     */
    int markResolved(long incidentId);
}
