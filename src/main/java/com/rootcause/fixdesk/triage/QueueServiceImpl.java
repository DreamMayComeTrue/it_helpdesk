package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.workflow.WorkRules;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every change follows the same order: check the role, load the ticket, check
 * that its status allows the change, then run an UPDATE that matches only while
 * the ticket is still in that status. Only after that UPDATE matched one row are
 * the decision row, the audit row and the event written.
 */
@Service
public class QueueServiceImpl implements QueueService {

    private static final String ENTITY = "TICKET";
    /** ai_decisions.reason is VARCHAR(200). */
    private static final int REASON_MIN = 5;
    private static final int REASON_MAX = 200;
    /** How many decisions the override page and the card on the ticket page list. */
    static final int OVERRIDE_PAGE_DECISIONS = 10;
    static final int TICKET_PAGE_DECISIONS = 5;

    static final String OVERRIDE_NOT_ACTIVE =
            "The priority can be changed only while a ticket is open or in progress.";
    static final String ASSIGN_NOT_OPEN =
            "Only an open ticket can be assigned. Once work has started, the ticket stays with its technician.";
    static final String CHANGED_JUST_NOW =
            "This ticket changed just now and was not updated. Check its status and try again.";

    private static final String OPEN = TicketStatus.OPEN.name();
    private static final String IN_PROGRESS = TicketStatus.IN_PROGRESS.name();

    private final TriageDao triageDao;
    private final AiDecisionDao aiDecisionDao;
    private final TicketDao ticketDao;
    private final QueueRanker queueRanker;
    private final OwnershipChecker ownershipChecker;
    private final WorkRules workRules;
    private final AuditService auditService;
    private final TriageProperties properties;
    private final ApplicationEventPublisher events;

    public QueueServiceImpl(TriageDao triageDao, AiDecisionDao aiDecisionDao, TicketDao ticketDao,
                            QueueRanker queueRanker, OwnershipChecker ownershipChecker, WorkRules workRules,
                            AuditService auditService, TriageProperties properties,
                            ApplicationEventPublisher events) {
        this.triageDao = triageDao;
        this.aiDecisionDao = aiDecisionDao;
        this.ticketDao = ticketDao;
        this.queueRanker = queueRanker;
        this.ownershipChecker = ownershipChecker;
        this.workRules = workRules;
        this.auditService = auditService;
        this.properties = properties;
        this.events = events;
    }

    // ---- the queue ----

    @Override
    public QueueView queue(SessionUser viewer) {
        // RoleGuard already keeps users off /triage; this is the second lock.
        if (viewer == null || !viewer.isStaff()) {
            refusedRole(viewer, "queue");
            throw new ForbiddenException("Only staff see the queue");
        }
        boolean admin = viewer.isAdmin();
        List<QueueRowData> waiting = admin ? triageDao.waitingAll() : triageDao.waitingForTechnician(viewer.id());
        List<QueueRowData> inProgress = admin ? triageDao.inProgressAll() : triageDao.inProgressFor(viewer.id());

        LocalDateTime now = queueRanker.now();
        List<QueueRow> waitingRows = rowsFor(viewer, waiting, now);
        return new QueueView(waitingRows, rowsFor(viewer, inProgress, now),
                queueRanker.isRanked(waitingRows.size()), admin);
    }

    /**
     * The rows this viewer may have, ranked. The SQL already selects only a technician's
     * own and free tickets; the same rule is applied here again, so a row of somebody
     * else's ticket could never reach the page.
     */
    private List<QueueRow> rowsFor(SessionUser viewer, List<QueueRowData> rows, LocalDateTime now) {
        List<QueueRowData> allowed = rows.stream()
                .filter(row -> workRules.canWork(viewer, row.assigneeId(), row.status()))
                .toList();
        return queueRanker.rank(allowed, now).stream()
                .map(row -> row.withCanStart(OPEN.equals(row.ticket().status())))
                .toList();
    }

    // ---- override ----

    @Override
    public OverridePage overridePage(SessionUser actor, long ticketId, String ip) {
        requireAdmin(actor, ticketId, "override", ip);
        Ticket ticket = load(ticketId);
        if (!isActive(ticket)) {
            throw new TicketStateException(OVERRIDE_NOT_ACTIVE);
        }
        return new OverridePage(TriageTicketSummary.of(ticket),
                aiDecisionDao.findByTicket(ticketId, OVERRIDE_PAGE_DECISIONS));
    }

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void override(SessionUser actor, long ticketId, Priority priority, String reason, String ip) {
        requireAdmin(actor, ticketId, "override", ip);
        Ticket ticket = load(ticketId);
        if (!isActive(ticket)) {
            throw new TicketStateException(OVERRIDE_NOT_ACTIVE);
        }
        if (priority == null) {
            throw new IllegalArgumentException("A priority is required");
        }
        String why = reason == null ? "" : reason.trim();
        if (why.length() < REASON_MIN || why.length() > REASON_MAX) {
            throw new IllegalArgumentException("The override reason is missing, too short or too long");
        }
        // The lowest score of the chosen priority: the ticket sits at the bottom of its new band.
        int score = RuleScorer.bandRange(priority, properties.bands())[0];

        if (triageDao.applyOverride(ticketId, priority.name(), score) != 1) {
            // Resolved, closed or cancelled between loading the ticket and this UPDATE.
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        // A new row; the earlier decisions stay. The two answers of the last assessment are carried over.
        UrgencyFlags flags = triageDao.findUrgencyFlags(ticketId).orElse(UrgencyFlags.UNKNOWN);
        aiDecisionDao.insert(ticketId, priority.name(), score, why, flags.dangerNow(), flags.soleAccessLost(),
                PrioritySource.ADMIN.name(), null);
        // The old and the new priority only: the reason is kept in the decision row, never in the audit log.
        auditService.log(actor.id(), "PRIORITY_OVERRIDDEN", ENTITY, ticketId,
                ticket.priority() + " -> " + priority.name(), ip);
    }

    // ---- assign ----

    @Override
    public AssignPage assignPage(SessionUser actor, long ticketId, String ip) {
        requireAdmin(actor, ticketId, "assign", ip);
        Ticket ticket = load(ticketId);
        if (!OPEN.equals(ticket.status())) {
            throw new TicketStateException(ASSIGN_NOT_OPEN);
        }
        Map<Long, TechnicianWorkload> loads = triageDao.workload().stream()
                .collect(Collectors.toMap(TechnicianWorkload::id, Function.identity(), (first, second) -> first));
        List<TechnicianOption> options = triageDao.assignableTechnicians().stream()
                .map(technician -> {
                    TechnicianWorkload load = loads.get(technician.id());
                    return new TechnicianOption(technician.id(), technician.name(), technician.dutyStatus(),
                            load == null ? 0 : load.openAssigned(), load == null ? 0 : load.inProgress());
                })
                .toList();
        return new AssignPage(TriageTicketSummary.of(ticket), options);
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void assign(SessionUser actor, long ticketId, long technicianId, String ip) {
        requireAdmin(actor, ticketId, "assign", ip);
        Ticket ticket = load(ticketId);
        if (!OPEN.equals(ticket.status())) {
            throw new TicketStateException(ASSIGN_NOT_OPEN);
        }

        // One statement checks the ticket and the person: an active technician who is ON_DUTY or BUSY.
        if (triageDao.assign(ticketId, technicianId) != 1) {
            throw new IllegalArgumentException("Not an assignable technician");
        }
        Long before = ticket.assigneeId();
        auditService.log(actor.id(), "TICKET_ASSIGNED", ENTITY, ticketId,
                "assignee " + technicianId + " (was " + (before == null ? "none" : before.toString()) + ")", ip);
        events.publishEvent(new TicketAssignedEvent(ticketId, technicianId, actor.id()));
    }

    // ---- workload ----

    @Override
    public List<TechnicianWorkload> workload(SessionUser actor) {
        // RoleGuard already keeps everyone else off /admin; this is the second lock.
        if (actor == null || !actor.isAdmin()) {
            refusedRole(actor, "workload");
            throw new ForbiddenException("Only an admin sees the workload");
        }
        return triageDao.workload();
    }

    // ---- the card on the ticket page ----

    @Override
    public Optional<AssessmentView> assessmentFor(SessionUser viewer, long ticketId, String ip) {
        if (viewer == null || !viewer.isStaff()) {
            // The reporter sees the priority badge of the ticket page, not how it was reached.
            return Optional.empty();
        }
        Ticket ticket = load(ticketId);
        if (!ownershipChecker.canViewTicket(viewer, ticket.reporterId(), ticket.assigneeId(), ticket.status())) {
            denied(viewer, ticketId, "assessment", ip);
        }
        List<AiDecision> decisions = aiDecisionDao.findByTicket(ticketId, TICKET_PAGE_DECISIONS);
        boolean unverified = false;
        if (UrgencyLevel.of(ticket.urgencyLevel()) == UrgencyLevel.LIFE_SAFETY) {
            UrgencyFlags flags = triageDao.findUrgencyFlags(ticketId).orElse(UrgencyFlags.UNKNOWN);
            unverified = !Boolean.TRUE.equals(flags.dangerNow());
        }
        String reason = decisions.isEmpty() ? null : decisions.get(0).reason();
        return Optional.of(new AssessmentView(ticket.priority(), ticket.priorityScore(), ticket.prioritySource(),
                reason, ticket.urgencyLevel(), unverified, decisions));
    }

    // ---- rules ----

    /**
     * Override and assign are for admins alone. RoleGuard already says so for the routes;
     * this is the second lock, and it answers before anything about the ticket is read.
     */
    private void requireAdmin(SessionUser actor, long ticketId, String attempt, String ip) {
        if (actor == null) {
            throw new ForbiddenException("No access to this ticket");
        }
        if (!actor.isAdmin()) {
            denied(actor, ticketId, attempt, ip);
        }
    }

    /**
     * Somebody got past RoleGuard with a role that page is not for: recorded with a fixed
     * code. These two methods read lists and are given no address.
     */
    private void refusedRole(SessionUser actor, String code) {
        if (actor != null) {
            auditService.log(actor.id(), "ACCESS_DENIED", null, null, code, null);
        }
    }

    private static boolean isActive(Ticket ticket) {
        return OPEN.equals(ticket.status()) || IN_PROGRESS.equals(ticket.status());
    }

    private Ticket load(long ticketId) {
        return ticketDao.findById(ticketId).orElseThrow(() -> new NotFoundException("Ticket not found"));
    }

    /** Records the refused attempt, then answers with the generic 403 page. */
    private void denied(SessionUser actor, long ticketId, String attempt, String ip) {
        auditService.log(actor.id(), "TICKET_ACCESS_DENIED", ENTITY, ticketId, attempt, ip);
        throw new ForbiddenException("No access to this ticket");
    }
}
