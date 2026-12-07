package com.rootcause.fixdesk.workflow;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.DutyService;
import com.rootcause.fixdesk.user.UserDao;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every change follows the same order: load the ticket, check that the actor may
 * see it, check that the actor may make this change, check that the status allows
 * it, then run an UPDATE that matches only while the ticket is still in that
 * status. Only after that UPDATE matched one row are the history row, the audit
 * row and the event written.
 */
@Service
public class StatusServiceImpl implements StatusService {

    private static final String ENTITY = "TICKET";
    /** ticket_status_history.note is VARCHAR(500); a resolution note and a reopen reason are kept there too. */
    private static final int NOTE_MIN = 5;
    private static final int NOTE_MAX = 500;
    /** tickets.rating_comment is VARCHAR(500). */
    private static final int COMMENT_MAX = 500;
    private static final int RATING_MIN = 1;
    private static final int RATING_MAX = 5;

    static final String CONFIRMED_NOTE = "Confirmed by the reporter";
    private static final String CHANGED_JUST_NOW =
            "This ticket changed just now and was not updated. Check its status and try again.";
    static final String TICKETS_CHANGED_WHILE_RESOLVING =
            "The tickets changed while resolving. Nothing was changed; please try again.";

    private static final String OPEN = TicketStatus.OPEN.name();
    private static final String IN_PROGRESS = TicketStatus.IN_PROGRESS.name();
    private static final String RESOLVED = TicketStatus.RESOLVED.name();
    private static final String CLOSED = TicketStatus.CLOSED.name();

    private final TicketDao ticketDao;
    private final StatusDao statusDao;
    private final StatusHistoryDao historyDao;
    private final IncidentDao incidentDao;
    private final OwnershipChecker ownershipChecker;
    private final WorkRules workRules;
    private final DutyService dutyService;
    private final UserDao userDao;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;

    public StatusServiceImpl(TicketDao ticketDao, StatusDao statusDao, StatusHistoryDao historyDao,
                             IncidentDao incidentDao, OwnershipChecker ownershipChecker, WorkRules workRules,
                             DutyService dutyService, UserDao userDao, AuditService auditService,
                             ApplicationEventPublisher events) {
        this.ticketDao = ticketDao;
        this.statusDao = statusDao;
        this.historyDao = historyDao;
        this.incidentDao = incidentDao;
        this.ownershipChecker = ownershipChecker;
        this.workRules = workRules;
        this.dutyService = dutyService;
        this.userDao = userDao;
        this.auditService = auditService;
        this.events = events;
    }

    // ---- the ticket page ----

    @Override
    public TicketWorkflowView panel(SessionUser viewer, long ticketId, String ip) {
        Ticket ticket = load(ticketId);
        requireView(viewer, ticket, "view", ip);

        String status = ticket.status();
        // The routes for confirm, reopen and rate are open to users only, so a button is offered to a user only.
        boolean reporter = viewer.role() == Role.USER && viewer.id() == ticket.reporterId();
        boolean resolved = RESOLVED.equals(status);
        boolean closed = CLOSED.equals(status);

        boolean canStart = OPEN.equals(status) && mayStart(viewer, ticket);
        boolean canResolve = IN_PROGRESS.equals(status) && mayResolve(viewer, ticket);
        boolean canClose = resolved && viewer.isAdmin();
        boolean canRate = closed && reporter && ticket.rating() == null;

        String ratingComment = ticket.rating() == null ? null : statusDao.findRatingComment(ticketId);
        // A note from before a reopen is history, not the current answer: it stays in the timeline only.
        String resolutionNote = resolved || closed ? ticket.resolutionNote() : null;
        IncidentBadge incident = ticket.incidentId() == null ? null
                : incidentDao.findById(ticket.incidentId())
                        .map(found -> new IncidentBadge(found.id(), found.title(), found.status()))
                        .orElse(null);

        return new TicketWorkflowView(ticketId, status, canStart, canResolve, canClose, resolved && reporter,
                resolved && reporter, canRate, ticket.rating(), ratingComment, resolutionNote,
                historyDao.findByTicket(ticketId), incident);
    }

    // ---- staff: start, resolve, close ----

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void changeStatus(SessionUser actor, long ticketId, TicketStatus to, String noteOrNull, String ip) {
        Ticket ticket = load(ticketId);
        if (to == TicketStatus.IN_PROGRESS) {
            start(actor, ticket, ip);
        } else if (to == TicketStatus.RESOLVED) {
            resolve(actor, ticket, noteOrNull, ip);
        } else if (to == TicketStatus.CLOSED) {
            close(actor, ticket, noteOrNull, ip);
        } else {
            // OPEN, CANCELLED or nothing: no staff member ever sets those here.
            requireView(actor, ticket, "status", ip);
            throw notAllowed(ticket);
        }
    }

    private void start(SessionUser actor, Ticket ticket, String ip) {
        long ticketId = ticket.id();
        requireView(actor, ticket, "start", ip);
        if (!mayStart(actor, ticket)) {
            denied(actor, ticketId, "start", ip);
        }
        if (!OPEN.equals(ticket.status())) {
            // Also a RESOLVED ticket: only its reporter reopens it.
            throw notAllowed(ticket);
        }

        // Who will hold the ticket: the technician it is assigned to, otherwise whoever starts it.
        long worker = ticket.assigneeId() != null ? ticket.assigneeId() : actor.id();
        lockStaff(worker);
        int rows = actor.isAdmin()
                ? statusDao.startAsAdmin(ticketId, actor.id())
                : statusDao.startAsTechnician(ticketId, actor.id());
        if (rows == 0) {
            // Somebody else started it, or it was cancelled, between loading the ticket and this UPDATE.
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        // Read again: an admin keeps a technician who was assigned already, and becomes the assignee otherwise.
        Long assigneeId = load(ticketId).assigneeId();
        if (assigneeId != null && assigneeId != worker) {
            // Assigned to somebody else between loading the ticket and the UPDATE: that person's row is
            // not the one locked above. Everything is rolled back; the next try locks the right one.
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        ticketDao.insertStatusHistory(ticketId, OPEN, IN_PROGRESS, actor.id(), null);
        auditService.log(actor.id(), "TICKET_STARTED", ENTITY, ticketId, "assignee " + assigneeId, ip);
        if (assigneeId != null) {
            dutyService.markBusyForWork(assigneeId, actor.id(), ticketId, ip);
        }
        events.publishEvent(new TicketStatusChangedEvent(ticketId, OPEN, IN_PROGRESS, actor.id()));
    }

    private void resolve(SessionUser actor, Ticket ticket, String noteOrNull, String ip) {
        long ticketId = ticket.id();
        requireView(actor, ticket, "resolve", ip);
        if (!mayResolve(actor, ticket)) {
            denied(actor, ticketId, "resolve", ip);
        }
        if (!IN_PROGRESS.equals(ticket.status())) {
            throw notAllowed(ticket);
        }
        String note = requiredText(noteOrNull, "resolution note");

        // Held until the count below has decided about the duty status. The assignee of a ticket in
        // progress never changes, so the one read with the ticket is the one to lock.
        lockStaff(ticket.assigneeId());
        int rows = actor.isAdmin()
                ? statusDao.resolveAsAdmin(ticketId, note)
                : statusDao.resolveAsAssignee(ticketId, actor.id(), note);
        if (rows == 0) {
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        ticketDao.insertStatusHistory(ticketId, IN_PROGRESS, RESOLVED, actor.id(), note);
        // The status it came from, never the note: ticket text stays out of the audit log.
        auditService.log(actor.id(), "TICKET_RESOLVED", ENTITY, ticketId, "from " + IN_PROGRESS, ip);
        releaseIfNothingLeft(ticket.assigneeId(), actor.id(), ticketId, ip);
        events.publishEvent(new TicketStatusChangedEvent(ticketId, IN_PROGRESS, RESOLVED, actor.id()));
    }

    private void close(SessionUser actor, Ticket ticket, String noteOrNull, String ip) {
        long ticketId = ticket.id();
        requireView(actor, ticket, "close", ip);
        if (!actor.isAdmin()) {
            denied(actor, ticketId, "close", ip);
        }
        if (!RESOLVED.equals(ticket.status())) {
            throw notAllowed(ticket);
        }
        String note = optionalText(noteOrNull, NOTE_MAX, "closing note");

        if (statusDao.closeAsAdmin(ticketId) == 0) {
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        ticketDao.insertStatusHistory(ticketId, RESOLVED, CLOSED, actor.id(), note);
        auditService.log(actor.id(), "TICKET_CLOSED", ENTITY, ticketId, null, ip);
        events.publishEvent(new TicketStatusChangedEvent(ticketId, RESOLVED, CLOSED, actor.id()));
    }

    // ---- the reporter: confirm, reopen, rate ----

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void confirm(SessionUser actor, long ticketId, String ip) {
        Ticket ticket = requireReporter(actor, ticketId, "confirm", ip);
        if (!RESOLVED.equals(ticket.status())) {
            throw notAllowed(ticket);
        }

        if (statusDao.confirmByOwner(ticketId, actor.id()) == 0) {
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        ticketDao.insertStatusHistory(ticketId, RESOLVED, CLOSED, actor.id(), CONFIRMED_NOTE);
        auditService.log(actor.id(), "TICKET_CONFIRMED", ENTITY, ticketId, null, ip);
        events.publishEvent(new TicketStatusChangedEvent(ticketId, RESOLVED, CLOSED, actor.id()));
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void reopen(SessionUser actor, long ticketId, String reason, String ip) {
        Ticket ticket = requireReporter(actor, ticketId, "reopen", ip);
        if (!RESOLVED.equals(ticket.status())) {
            throw notAllowed(ticket);
        }
        String why = requiredText(reason, "reopen reason");

        // The technician has work again: the same lock as for a start.
        lockStaff(ticket.assigneeId());
        if (statusDao.reopenByOwner(ticketId, actor.id()) == 0) {
            throw new TicketStateException(CHANGED_JUST_NOW);
        }
        ticketDao.insertStatusHistory(ticketId, RESOLVED, IN_PROGRESS, actor.id(), why);
        // The reason is kept in the status history only, never in the audit log.
        auditService.log(actor.id(), "TICKET_REOPENED", ENTITY, ticketId, null, ip);
        if (ticket.assigneeId() != null) {
            // The same technician has work again.
            dutyService.markBusyForWork(ticket.assigneeId(), actor.id(), ticketId, ip);
        }
        events.publishEvent(new TicketStatusChangedEvent(ticketId, RESOLVED, IN_PROGRESS, actor.id()));
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void rate(SessionUser actor, long ticketId, int rating, String commentOrNull, String ip) {
        Ticket ticket = requireReporter(actor, ticketId, "rate", ip);
        if (!CLOSED.equals(ticket.status())) {
            throw new TicketStateException("A ticket can be rated once it is closed.");
        }
        if (ticket.rating() != null) {
            throw new TicketStateException("This ticket has already been rated.");
        }
        if (rating < RATING_MIN || rating > RATING_MAX) {
            throw new IllegalArgumentException("Rating is out of range");
        }
        String comment = optionalText(commentOrNull, COMMENT_MAX, "rating comment");

        if (statusDao.rateByOwner(ticketId, actor.id(), rating, comment) == 0) {
            // Rated a moment ago in another tab: the UPDATE only matches a ticket without a rating.
            throw new TicketStateException("This ticket has already been rated.");
        }
        // Not a status change, so no history row. The number only: the comment stays out of the audit log.
        auditService.log(actor.id(), "TICKET_RATED", ENTITY, ticketId, "rating=" + rating, ip);
    }

    // ---- after a cancel (Module 2) ----

    // Called after the cancel has committed, so it cannot join that transaction: it opens its own.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void releaseAfterCancel(long ticketId, String fromStatus, Long assigneeId) {
        if (!IN_PROGRESS.equals(fromStatus)) {
            // A ticket that was only OPEN never made anyone BUSY.
            return;
        }
        lockStaff(assigneeId);
        releaseIfNothingLeft(assigneeId, null, ticketId, null);
    }

    // ---- for an incident that is being resolved ----

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public boolean resolveForIncident(SessionUser actor, long ticketId, long incidentId, String note, String ip) {
        String fix = requiredText(note, "resolution note");
        Ticket ticket = ticketDao.findById(ticketId).orElse(null);
        if (ticket == null || ticket.incidentId() == null || ticket.incidentId() != incidentId) {
            return false;
        }
        if (!canView(actor, ticket) || !workRules.canWork(actor, ticket)) {
            return false;
        }

        boolean open = OPEN.equals(ticket.status());
        if (!open && !IN_PROGRESS.equals(ticket.status())) {
            return false;
        }
        if (open) {
            int started = actor.isAdmin()
                    ? statusDao.startAsAdmin(ticketId, actor.id())
                    : statusDao.startAsTechnician(ticketId, actor.id());
            if (started == 0) {
                return false;
            }
            ticketDao.insertStatusHistory(ticketId, OPEN, IN_PROGRESS, actor.id(),
                    "Started for incident " + incidentId);
            Long assigneeId = load(ticketId).assigneeId();
            auditService.log(actor.id(), "TICKET_STARTED", ENTITY, ticketId, "assignee " + assigneeId, ip);
            events.publishEvent(new TicketStatusChangedEvent(ticketId, OPEN, IN_PROGRESS, actor.id()));
        }

        int resolved = actor.isAdmin()
                ? statusDao.resolveAsAdmin(ticketId, fix)
                : statusDao.resolveAsAssignee(ticketId, actor.id(), fix);
        if (resolved == 0) {
            if (open) {
                // This transaction started the ticket itself a moment ago, so nobody else can have moved it.
                // Stop and roll everything back rather than leave a ticket started with nobody marked busy.
                // Not a ForbiddenException, so the transaction of the caller is rolled back as a whole.
                throw new TicketStateException(TICKETS_CHANGED_WHILE_RESOLVING);
            }
            return false;
        }
        ticketDao.insertStatusHistory(ticketId, IN_PROGRESS, RESOLVED, actor.id(), fix);
        auditService.log(actor.id(), "TICKET_RESOLVED", ENTITY, ticketId, "from " + IN_PROGRESS, ip);
        events.publishEvent(new TicketStatusChangedEvent(ticketId, IN_PROGRESS, RESOLVED, actor.id()));
        return true;
    }

    // ---- rules ----

    private boolean canView(SessionUser actor, Ticket ticket) {
        return ownershipChecker.canViewTicket(actor, ticket.reporterId(), ticket.assigneeId(), ticket.status());
    }

    /** RoleGuard already keeps users off the status route; this is the second lock. */
    private boolean mayStart(SessionUser actor, Ticket ticket) {
        return actor.isStaff() && workRules.canWork(actor, ticket);
    }

    /** An admin, or the technician the ticket is assigned to. A free ticket has to be started first. */
    private static boolean mayResolve(SessionUser actor, Ticket ticket) {
        return actor.isAdmin()
                || (actor.isTechnician() && ticket.assigneeId() != null && ticket.assigneeId() == actor.id());
    }

    private void requireView(SessionUser actor, Ticket ticket, String attempt, String ip) {
        if (!canView(actor, ticket)) {
            denied(actor, ticket.id(), attempt, ip);
        }
    }

    /** Confirm, reopen and rate are for the reporter alone: an admin or the assignee is refused. */
    private Ticket requireReporter(SessionUser actor, long ticketId, String attempt, String ip) {
        Ticket ticket = load(ticketId);
        requireView(actor, ticket, attempt, ip);
        if (actor.id() != ticket.reporterId()) {
            denied(actor, ticketId, attempt, ip);
        }
        return ticket;
    }

    /**
     * Locks the row of the staff member whose work starts or ends, until the transaction
     * ends. Without it a start and a resolve of two of their tickets at the same moment
     * could each miss the other: the start finds them BUSY already, the resolve counts
     * no ticket in progress and sets them ON_DUTY. Always taken before the ticket row is
     * changed, so two transactions never wait for each other.
     */
    private void lockStaff(Long staffId) {
        if (staffId != null) {
            userDao.lockById(staffId);
        }
    }

    /**
     * BUSY goes back to ON_DUTY only when this person has no ticket in progress any more.
     * The caller holds the lock on their row, so the count cannot miss a ticket that is
     * being started.
     */
    private void releaseIfNothingLeft(Long assigneeId, Long actorId, long ticketId, String ip) {
        if (assigneeId != null && statusDao.countInProgressByAssignee(assigneeId) == 0) {
            dutyService.releaseAfterWork(assigneeId, actorId, ticketId, ip);
        }
    }

    private Ticket load(long ticketId) {
        return ticketDao.findById(ticketId).orElseThrow(() -> new NotFoundException("Ticket not found"));
    }

    private static TicketStateException notAllowed(Ticket ticket) {
        String label = TicketStatus.labelOf(ticket.status());
        String article = label != null && !label.isEmpty() && "AEIOU".indexOf(label.charAt(0)) >= 0 ? "an" : "a";
        return new TicketStateException("This change is not allowed for " + article + " " + label + " ticket.");
    }

    /** Trimmed text of 5 to 500 characters; the controller has already told the user why. */
    private static String requiredText(String value, String what) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() < NOTE_MIN || trimmed.length() > NOTE_MAX) {
            throw new IllegalArgumentException("The " + what + " is missing, too short or too long");
        }
        return trimmed;
    }

    /** Trimmed text, or null when nothing was typed. */
    private static String optionalText(String value, int max, String what) {
        String trimmed = value == null || value.isBlank() ? null : value.trim();
        if (trimmed != null && trimmed.length() > max) {
            throw new IllegalArgumentException("The " + what + " is too long");
        }
        return trimmed;
    }

    /** Records the refused attempt, then answers with the generic 403 page. */
    private void denied(SessionUser actor, long ticketId, String attempt, String ip) {
        auditService.log(actor.id(), "TICKET_ACCESS_DENIED", ENTITY, ticketId, attempt, ip);
        throw new ForbiddenException("No access to this ticket");
    }
}
