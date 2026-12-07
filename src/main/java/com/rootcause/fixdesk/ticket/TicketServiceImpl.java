package com.rootcause.fixdesk.ticket;

import java.util.ArrayList;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TicketServiceImpl implements TicketService {

    private static final String ENTITY = "TICKET";
    /** Column sizes: tickets.title is VARCHAR(150); the description limit is the form's. */
    private static final int TITLE_MAX = 150;
    private static final int DESCRIPTION_MAX = 5000;
    /** ticket_status_history.note is VARCHAR(500). */
    private static final int REASON_MAX = 500;

    private final TicketDao ticketDao;
    private final CategoryDao categoryDao;
    private final LocationDao locationDao;
    private final OwnershipChecker ownershipChecker;
    private final AuditService auditService;
    private final ApplicationEventPublisher events;
    private final CampusProperties campus;

    public TicketServiceImpl(TicketDao ticketDao, CategoryDao categoryDao, LocationDao locationDao,
                             OwnershipChecker ownershipChecker, AuditService auditService,
                             ApplicationEventPublisher events, CampusProperties campus) {
        this.ticketDao = ticketDao;
        this.categoryDao = categoryDao;
        this.locationDao = locationDao;
        this.ownershipChecker = ownershipChecker;
        this.auditService = auditService;
        this.events = events;
        this.campus = campus;
    }

    @Override
    public TicketFormOptions newFormOptions() {
        return new TicketFormOptions(categoryDao.findAll(), locationDao.findVisible(), campus.phone());
    }

    @Override
    @Transactional
    public long create(SessionUser actor, TicketForm form, String ip) {
        // RoleGuard already keeps staff off /tickets/new; this is the second lock.
        if (actor.role() != Role.USER) {
            throw new ForbiddenException("Only users report tickets");
        }
        String title = text(form.getTitle(), TITLE_MAX, "title");
        String description = text(form.getDescription(), DESCRIPTION_MAX, "description");
        long categoryId = chosen(form.getCategoryId(), "category");
        long locationId = chosen(form.getLocationId(), "location");
        if (form.getFormInDanger() == null || form.getFormHasAlternative() == null) {
            throw new IllegalArgumentException("Both safety questions need an answer");
        }
        boolean inDanger = form.getFormInDanger();
        boolean hasAlternative = form.getFormHasAlternative();
        if (!categoryDao.exists(categoryId)) {
            throw new IllegalArgumentException("Unknown category");
        }
        if (!locationDao.isVisible(locationId)) {
            throw new IllegalArgumentException("Unknown or hidden location");
        }

        long id = ticketDao.insert(new NewTicket(title, description, categoryId, locationId, actor.id(),
                inDanger, hasAlternative));
        ticketDao.insertStatusHistory(id, null, TicketStatus.OPEN.name(), actor.id(), null);
        // Ids and the two answers only: ticket text never goes into the audit log.
        auditService.log(actor.id(), "TICKET_CREATED", ENTITY, id,
                "category=" + categoryId + " location=" + locationId + " inDanger=" + inDanger
                        + " hasAlternative=" + hasAlternative, ip);
        events.publishEvent(new TicketCreatedEvent(id, actor.id(), inDanger));
        return id;
    }

    @Override
    public List<TicketSummary> listMine(SessionUser actor, TicketStatus filterOrNull) {
        List<TicketSummary> mine = ticketDao.findByReporter(actor.id());
        if (filterOrNull == null) {
            return mine;
        }
        return mine.stream().filter(ticket -> filterOrNull.name().equals(ticket.status())).toList();
    }

    @Override
    public TicketView get(SessionUser actor, long ticketId, String ip) {
        Ticket ticket = load(ticketId);
        if (!ownershipChecker.canViewTicket(actor, ticket.reporterId(), ticket.assigneeId(), ticket.status())) {
            denied(actor, ticketId, "view", ip);
        }
        boolean owner = actor.role() == Role.USER && actor.id() == ticket.reporterId();
        boolean open = TicketStatus.OPEN.name().equals(ticket.status());
        boolean inProgress = TicketStatus.IN_PROGRESS.name().equals(ticket.status());
        Location location = locationDao.findById(ticket.locationId()).orElse(null);
        return new TicketView(ticket.id(), ticket.title(), ticket.description(), ticket.status(),
                ticket.priority(), ticket.urgencyLevel(), ticket.categoryName(), ticket.locationName(),
                ticket.locationBuilding(), location != null && location.critical(),
                location == null ? null : location.criticalNote(), ticket.reporterName(),
                ticket.assigneeName(), ticket.formInDanger(), ticket.formHasAlternative(),
                ticket.createdAt(), ticket.updatedAt(), owner && open, owner && (open || inProgress),
                ticket.attachmentPath() != null, campus.phone());
    }

    @Override
    public TicketEditForm editForm(SessionUser actor, long ticketId, String ip) {
        Ticket ticket = requireOwner(actor, ticketId, "edit", ip);
        requireOpen(ticket);
        TicketEditForm form = new TicketEditForm();
        form.setTitle(ticket.title());
        form.setDescription(ticket.description());
        form.setCategoryId(ticket.categoryId());
        form.setLocationId(ticket.locationId());
        return form;
    }

    @Override
    public TicketFormOptions editFormOptions(SessionUser actor, long ticketId, String ip) {
        Ticket ticket = requireOwner(actor, ticketId, "edit", ip);
        List<Location> locations = new ArrayList<>(locationDao.findVisible());
        if (locations.stream().noneMatch(location -> location.id() == ticket.locationId())) {
            // Hidden after the ticket was reported: still offered for this ticket, so saving does not move it.
            locationDao.findById(ticket.locationId()).ifPresent(locations::add);
        }
        return new TicketFormOptions(categoryDao.findAll(), List.copyOf(locations), campus.phone());
    }

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public boolean update(SessionUser actor, long ticketId, TicketEditForm form, String ip) {
        Ticket ticket = requireOwner(actor, ticketId, "edit", ip);
        requireOpen(ticket);
        String title = text(form.getTitle(), TITLE_MAX, "title");
        String description = text(form.getDescription(), DESCRIPTION_MAX, "description");
        long categoryId = chosen(form.getCategoryId(), "category");
        long locationId = chosen(form.getLocationId(), "location");
        if (!categoryDao.exists(categoryId)) {
            throw new IllegalArgumentException("Unknown category");
        }
        // The ticket may keep its own location even when that one is hidden now.
        if (locationId != ticket.locationId() && !locationDao.isVisible(locationId)) {
            throw new IllegalArgumentException("Unknown or hidden location");
        }

        List<String> changed = new ArrayList<>();
        if (!title.equals(ticket.title())) {
            changed.add("title");
        }
        if (!description.equals(ticket.description())) {
            changed.add("description");
        }
        if (categoryId != ticket.categoryId()) {
            changed.add("category");
        }
        if (locationId != ticket.locationId()) {
            changed.add("location");
        }
        if (changed.isEmpty()) {
            // Saved without changing anything: no write, so nothing to audit or to assess again.
            return false;
        }

        int rows = ticketDao.updateByOwnerWhileOpen(ticketId, actor.id(), title, description, categoryId,
                locationId);
        if (rows == 0) {
            // A technician started work between loading the ticket and this UPDATE.
            throw new TicketStateException("This ticket changed while you were editing. It can no longer be edited.");
        }
        // Field names only: ticket text never goes into the audit log.
        auditService.log(actor.id(), "TICKET_UPDATED", ENTITY, ticketId,
                "changed: " + String.join(", ", changed), ip);
        events.publishEvent(new TicketUpdatedEvent(ticketId));
        return true;
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public void cancel(SessionUser actor, long ticketId, String reasonOrNull, String ip) {
        Ticket ticket = requireOwner(actor, ticketId, "cancel", ip);
        String from = ticket.status();
        if (!TicketStatus.OPEN.name().equals(from) && !TicketStatus.IN_PROGRESS.name().equals(from)) {
            throw new TicketStateException("This ticket can no longer be cancelled.");
        }
        String reason = reasonOrNull == null || reasonOrNull.isBlank() ? null : reasonOrNull.trim();
        if (reason != null && reason.length() > REASON_MAX) {
            throw new IllegalArgumentException("Cancel reason is too long");
        }

        if (ticketDao.cancelByOwner(ticketId, actor.id(), from) == 0) {
            // The status moved between loading the ticket and this UPDATE.
            throw new TicketStateException(
                    "This ticket changed just now and was not cancelled. Check its status and try again.");
        }
        ticketDao.insertStatusHistory(ticketId, from, TicketStatus.CANCELLED.name(), actor.id(), reason);
        auditService.log(actor.id(), "TICKET_CANCELLED", ENTITY, ticketId, "from " + from, ip);
        // Module 4 listens after the commit and returns a BUSY technician with no ticket left to ON_DUTY.
        events.publishEvent(new TicketCancelledEvent(ticketId, actor.id(), from, ticket.assigneeId()));
    }

    private Ticket load(long ticketId) {
        return ticketDao.findById(ticketId).orElseThrow(() -> new NotFoundException("Ticket not found"));
    }

    /**
     * Edit and cancel are for the reporter alone. An admin or the assigned technician
     * can read the ticket but is not its owner.
     */
    private Ticket requireOwner(SessionUser actor, long ticketId, String attempt, String ip) {
        Ticket ticket = load(ticketId);
        if (actor.id() != ticket.reporterId()) {
            denied(actor, ticketId, attempt, ip);
        }
        return ticket;
    }

    private static void requireOpen(Ticket ticket) {
        if (!TicketStatus.OPEN.name().equals(ticket.status())) {
            throw new TicketStateException("Only open tickets can be edited.");
        }
    }

    /** Trimmed text that is not empty and fits its column; the controller has already told the user why. */
    private static String text(String value, int max, String field) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty() || trimmed.length() > max) {
            throw new IllegalArgumentException("Ticket " + field + " is missing or too long");
        }
        return trimmed;
    }

    private static long chosen(Long id, String field) {
        if (id == null) {
            throw new IllegalArgumentException("No " + field + " chosen");
        }
        return id;
    }

    /** Records the refused attempt, then answers with the generic 403 page. */
    private void denied(SessionUser actor, long ticketId, String attempt, String ip) {
        auditService.log(actor.id(), "TICKET_ACCESS_DENIED", ENTITY, ticketId, attempt, ip);
        throw new ForbiddenException("No access to this ticket");
    }
}
