package com.rootcause.fixdesk.workflow;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.LocationDao;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IncidentServiceImpl implements IncidentService {

    private static final String INCIDENT = "INCIDENT";
    private static final String TICKET = "TICKET";
    /** incidents.title is VARCHAR(150). */
    private static final int TITLE_MIN = 5;
    private static final int TITLE_MAX = 150;
    /** The note becomes each ticket's resolution note and its history note (VARCHAR(500)). */
    private static final int NOTE_MIN = 5;
    private static final int NOTE_MAX = 500;
    private static final int MAX_TICKETS_AT_ONCE = 50;

    private static final String ALREADY_RESOLVED = "This incident is already resolved.";
    private static final String CHANGED_JUST_NOW =
            "This ticket or the incident changed just now. Check the incident and try again.";
    private static final String TICKETS_CHANGED_WHILE_RESOLVING =
            "The tickets changed while resolving. Nothing was changed; please try again.";

    /** Audit detail of a refused role, and of a ticket left out of a new incident. Fixed codes, never text. */
    private static final String DENIED_CODE = "incidents";
    private static final String CREATE_ATTEMPT = "incident-create";

    private final IncidentDao incidentDao;
    private final TicketDao ticketDao;
    private final LocationDao locationDao;
    private final StatusDao statusDao;
    private final StatusService statusService;
    private final DutyService dutyService;
    private final UserDao userDao;
    private final OwnershipChecker ownershipChecker;
    private final WorkRules workRules;
    private final AuditService auditService;
    private final IncidentProperties properties;

    public IncidentServiceImpl(IncidentDao incidentDao, TicketDao ticketDao, LocationDao locationDao,
                               StatusDao statusDao, StatusService statusService, DutyService dutyService,
                               UserDao userDao, OwnershipChecker ownershipChecker, WorkRules workRules,
                               AuditService auditService, IncidentProperties properties) {
        this.incidentDao = incidentDao;
        this.ticketDao = ticketDao;
        this.locationDao = locationDao;
        this.statusDao = statusDao;
        this.statusService = statusService;
        this.dutyService = dutyService;
        this.userDao = userDao;
        this.ownershipChecker = ownershipChecker;
        this.workRules = workRules;
        this.auditService = auditService;
        this.properties = properties;
    }

    // ---- reading ----

    @Override
    public List<IncidentSummary> list(SessionUser actor) {
        requireStaff(actor, null);
        return incidentDao.findAll();
    }

    /** Tickets at one location in one category. */
    private record Group(long locationId, long categoryId) {
    }

    @Override
    public List<IncidentSuggestion> suggestions(SessionUser actor) {
        requireStaff(actor, null);
        Map<Group, List<UnlinkedTicket>> groups = new LinkedHashMap<>();
        for (UnlinkedTicket ticket : incidentDao.findUnlinkedActive()) {
            groups.computeIfAbsent(new Group(ticket.locationId(), ticket.categoryId()), key -> new ArrayList<>())
                    .add(ticket);
        }

        Duration window = Duration.ofMinutes(properties.suggest().windowMinutes());
        int minReports = properties.suggest().minReports();
        List<IncidentSuggestion> suggestions = new ArrayList<>();
        for (List<UnlinkedTicket> group : groups.values()) {
            // Close in time is measured from the newest report of the group, not from now.
            LocalDateTime newest = group.stream().map(UnlinkedTicket::createdAt)
                    .max(Comparator.naturalOrder()).orElseThrow();
            LocalDateTime earliest = newest.minus(window);
            List<UnlinkedTicket> close = group.stream()
                    .filter(ticket -> !ticket.createdAt().isBefore(earliest)).toList();
            if (close.size() < minReports) {
                continue;
            }
            // A technician is offered only tickets they may work on, and no hint about the others.
            List<UnlinkedTicket> offered = close.stream()
                    .filter(ticket -> workRules.canWork(actor, ticket.assigneeId(), ticket.status())).toList();
            if (offered.size() < minReports) {
                continue;
            }
            UnlinkedTicket first = offered.get(0);
            suggestions.add(new IncidentSuggestion(first.locationId(), first.locationLabel(),
                    first.categoryName(), offered.stream().map(UnlinkedTicket::id).toList(),
                    offered.stream().map(UnlinkedTicket::createdAt).min(Comparator.naturalOrder()).orElseThrow(),
                    offered.stream().map(UnlinkedTicket::createdAt).max(Comparator.naturalOrder()).orElseThrow()));
        }
        // The group with the newest report first.
        suggestions.sort(Comparator.comparing(IncidentSuggestion::last).reversed()
                .thenComparing(IncidentSuggestion::locationLabel)
                .thenComparing(IncidentSuggestion::categoryName));
        return List.copyOf(suggestions);
    }

    @Override
    public IncidentFormOptions formOptions(SessionUser actor) {
        requireStaff(actor, null);
        return new IncidentFormOptions(locationDao.findVisible(), candidatesFor(actor));
    }

    @Override
    public IncidentDetail detail(SessionUser actor, long incidentId) {
        requireStaff(actor, null);
        Incident incident = load(incidentId);
        List<LinkedTicketRow> rows = incidentDao.findTickets(incidentId).stream()
                .map(ticket -> row(actor, ticket)).toList();
        // Nothing can be linked to a resolved incident, so nothing is offered.
        List<LinkCandidate> candidates = incident.open() ? candidatesFor(actor) : List.of();
        return new IncidentDetail(incident, rows, candidates);
    }

    /** A technician who may not view the ticket learns its number and status, nothing else. */
    private LinkedTicketRow row(SessionUser actor, LinkedTicket ticket) {
        boolean viewable = ownershipChecker.canViewTicket(actor, ticket.reporterId(), ticket.assigneeId(),
                ticket.status());
        if (!viewable) {
            return new LinkedTicketRow(ticket.id(), null, ticket.status(), null, null, false);
        }
        return new LinkedTicketRow(ticket.id(), ticket.title(), ticket.status(), ticket.priority(),
                ticket.assigneeName(), true);
    }

    /** The unlinked OPEN and IN_PROGRESS tickets this person may work on, oldest first. */
    private List<LinkCandidate> candidatesFor(SessionUser actor) {
        return incidentDao.findUnlinkedActive().stream()
                .filter(ticket -> workRules.canWork(actor, ticket.assigneeId(), ticket.status()))
                .map(ticket -> new LinkCandidate(ticket.id(), ticket.title(), ticket.status(),
                        ticket.locationLabel(), ticket.categoryName()))
                .toList();
    }

    // ---- changes ----

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public long create(SessionUser actor, String title, Long locationIdOrNull, List<Long> ticketIds, String ip) {
        requireStaff(actor, ip);
        String name = text(title, TITLE_MIN, TITLE_MAX, "incident title");
        if (locationIdOrNull != null && !locationDao.isVisible(locationIdOrNull)) {
            throw new IllegalArgumentException("Unknown or hidden location");
        }
        // The same ticket listed twice is linked once.
        Set<Long> wanted = new LinkedHashSet<>();
        if (ticketIds != null) {
            ticketIds.stream().filter(Objects::nonNull).forEach(wanted::add);
        }
        if (wanted.size() > MAX_TICKETS_AT_ONCE) {
            throw new IllegalArgumentException("Too many tickets for one incident");
        }

        long incidentId = incidentDao.insert(name, locationIdOrNull, actor.id());
        // The location id only: the title never goes into the audit log.
        auditService.log(actor.id(), "INCIDENT_CREATED", INCIDENT, incidentId,
                "location=" + (locationIdOrNull == null ? "none" : locationIdOrNull), ip);
        for (long ticketId : wanted) {
            Ticket ticket = ticketDao.findById(ticketId).orElse(null);
            if (ticket == null) {
                continue;
            }
            if (!mayWorkOn(actor, ticket)) {
                // Left out without a word to the actor about why: the form only ever offered tickets this
                // person may work on, so the attempt is recorded. The incident is still created.
                auditService.log(actor.id(), "TICKET_ACCESS_DENIED", TICKET, ticketId, CREATE_ATTEMPT, ip);
                continue;
            }
            if (incidentDao.link(ticketId, incidentId) == 1) {
                auditService.log(actor.id(), "INCIDENT_TICKET_LINKED", TICKET, ticketId, "incident " + incidentId,
                        ip);
            }
        }
        return incidentId;
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void link(SessionUser actor, long incidentId, long ticketId, String ip) {
        requireStaff(actor, ip);
        Incident incident = load(incidentId);
        Ticket ticket = requireWorkable(actor, ticketId, "link", ip);
        if (!incident.open()) {
            throw new TicketStateException(ALREADY_RESOLVED);
        }
        if (ticket.incidentId() != null) {
            throw new TicketStateException(ticket.incidentId() == incidentId
                    ? "This ticket is already linked to this incident."
                    : "This ticket already belongs to another incident. Detach it there first.");
        }
        if (!isActive(ticket)) {
            throw new TicketStateException("Only open tickets and tickets in progress can be linked.");
        }

        if (incidentDao.link(ticketId, incidentId) == 0) {
            // The ticket was finished or linked elsewhere, or the incident was resolved, a moment ago.
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        auditService.log(actor.id(), "INCIDENT_TICKET_LINKED", TICKET, ticketId, "incident " + incidentId, ip);
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void detach(SessionUser actor, long incidentId, long ticketId, String ip) {
        requireStaff(actor, ip);
        Incident incident = load(incidentId);
        Ticket ticket = requireWorkable(actor, ticketId, "detach", ip);
        if (!incident.open()) {
            // A resolved incident keeps the tickets it was resolved with.
            throw new TicketStateException(ALREADY_RESOLVED);
        }
        if (ticket.incidentId() == null || ticket.incidentId() != incidentId) {
            throw new TicketStateException("This ticket is not linked to this incident.");
        }

        if (incidentDao.detach(ticketId, incidentId) == 0) {
            // The ticket was detached already, or the incident was resolved, a moment ago.
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        auditService.log(actor.id(), "INCIDENT_TICKET_DETACHED", TICKET, ticketId, "incident " + incidentId, ip);
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public IncidentResolveResult resolveAll(SessionUser actor, long incidentId, String note, String ip) {
        requireStaff(actor, ip);
        Incident incident = load(incidentId);
        if (!incident.open()) {
            throw new TicketStateException(ALREADY_RESOLVED);
        }
        String fix = text(note, NOTE_MIN, NOTE_MAX, "resolution note");

        List<LinkedTicket> linkedTickets = incidentDao.findTickets(incidentId);
        SortedSet<Long> lockedStaff = lockStaffOf(actor, linkedTickets);

        int resolved = 0;
        int skipped = 0;
        Set<Long> resolvedIds = new LinkedHashSet<>();
        for (LinkedTicket linked : linkedTickets) {
            if (!isActive(linked.status())) {
                // Resolved, closed or cancelled already: nothing to do, and not a skip.
                continue;
            }
            if (statusService.resolveForIncident(actor, linked.id(), incidentId, fix, ip)) {
                resolved++;
                resolvedIds.add(linked.id());
            } else {
                skipped++;
            }
        }
        releaseThoseWithNothingLeft(actor, incidentId, resolvedIds, lockedStaff, ip);

        // The UPDATE itself looks for a ticket that is still active, so one linked a moment ago by
        // somebody else keeps the incident open.
        boolean incidentResolved = incidentDao.markResolved(incidentId) == 1;
        if (incidentResolved) {
            // Counts only: neither the title nor the note goes into the audit log.
            auditService.log(actor.id(), "INCIDENT_RESOLVED", INCIDENT, incidentId,
                    "resolved=" + resolved + " skipped=" + skipped, ip);
        }
        return new IncidentResolveResult(resolved, skipped, incidentResolved);
    }

    /**
     * Locks the row of everyone whose ticket is about to be resolved here: the assignee,
     * or the actor for a ticket nobody holds yet. Taken before any ticket row is changed
     * and lowest id first, so a start or a resolve of another of their tickets at the
     * same moment waits, and two such transactions never wait for each other.
     */
    private SortedSet<Long> lockStaffOf(SessionUser actor, List<LinkedTicket> linkedTickets) {
        SortedSet<Long> staff = new TreeSet<>();
        for (LinkedTicket linked : linkedTickets) {
            if (isActive(linked.status()) && workRules.canWork(actor, linked.assigneeId(), linked.status())) {
                staff.add(linked.assigneeId() != null ? linked.assigneeId() : actor.id());
            }
        }
        staff.forEach(userDao::lockById);
        return staff;
    }

    /**
     * Once all tickets are done: each technician whose ticket was resolved here and who
     * has no other ticket in progress goes from BUSY back to ON_DUTY. The assignees are
     * read again, because a ticket that was OPEN got its assignee only when it was started.
     */
    private void releaseThoseWithNothingLeft(SessionUser actor, long incidentId, Set<Long> resolvedIds,
                                             Set<Long> lockedStaff, String ip) {
        if (resolvedIds.isEmpty()) {
            return;
        }
        Map<Long, Long> lastTicketByAssignee = new LinkedHashMap<>();
        for (LinkedTicket linked : incidentDao.findTickets(incidentId)) {
            if (linked.assigneeId() != null && resolvedIds.contains(linked.id())) {
                lastTicketByAssignee.put(linked.assigneeId(), linked.id());
            }
        }
        lastTicketByAssignee.forEach((assigneeId, ticketId) -> {
            if (!lockedStaff.contains(assigneeId)) {
                // The ticket went to somebody else between the first read and its UPDATE, so that person's
                // row is not locked and the count could miss a ticket. Everything is rolled back.
                throw new TicketStateException(TICKETS_CHANGED_WHILE_RESOLVING);
            }
            if (statusDao.countInProgressByAssignee(assigneeId) == 0) {
                dutyService.releaseAfterWork(assigneeId, actor.id(), ticketId, ip);
            }
        });
    }

    // ---- rules ----

    /**
     * RoleGuard already keeps users off /incidents; this is the second lock. Somebody who
     * gets this far past the first one is recorded, with a fixed code and nothing else.
     *
     * @param ip the caller's address, or null where the method is not given one
     */
    private void requireStaff(SessionUser actor, String ip) {
        if (actor == null) {
            throw new ForbiddenException("Only staff work with incidents");
        }
        if (!actor.isStaff()) {
            auditService.log(actor.id(), "ACCESS_DENIED", null, null, DENIED_CODE, ip);
            throw new ForbiddenException("Only staff work with incidents");
        }
    }

    private boolean mayWorkOn(SessionUser actor, Ticket ticket) {
        return ownershipChecker.canViewTicket(actor, ticket.reporterId(), ticket.assigneeId(), ticket.status())
                && workRules.canWork(actor, ticket);
    }

    /** The ticket, when the actor may see it and work on it; otherwise the attempt is audited and refused. */
    private Ticket requireWorkable(SessionUser actor, long ticketId, String attempt, String ip) {
        Ticket ticket = ticketDao.findById(ticketId).orElseThrow(() -> new NotFoundException("Ticket not found"));
        if (!mayWorkOn(actor, ticket)) {
            auditService.log(actor.id(), "TICKET_ACCESS_DENIED", TICKET, ticketId, attempt, ip);
            throw new ForbiddenException("No access to this ticket");
        }
        return ticket;
    }

    private Incident load(long incidentId) {
        return incidentDao.findById(incidentId).orElseThrow(() -> new NotFoundException("Incident not found"));
    }

    private static boolean isActive(Ticket ticket) {
        return isActive(ticket.status());
    }

    private static boolean isActive(String status) {
        return TicketStatus.OPEN.name().equals(status) || TicketStatus.IN_PROGRESS.name().equals(status);
    }

    /** Trimmed text within its length limits; the controller has already told the user why. */
    private static String text(String value, int min, int max, String what) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() < min || trimmed.length() > max) {
            throw new IllegalArgumentException("The " + what + " is missing, too short or too long");
        }
        return trimmed;
    }
}
