package com.rootcause.fixdesk.comment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.ticket.TicketStatus;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step 1 of the escalation ladder. The start trusts the database and not the
 * event: it locks the ticket row, reads the status and the urgency stored there,
 * and does nothing unless both still call for this alert and no alert of this
 * level exists yet. Notification text is a fixed sentence with the ticket number
 * and the level; ticket text never leaves the tickets table here.
 */
@Service
public class EscalationStarterImpl implements EscalationStarter {

    private static final String TICKET = "TICKET";

    private final EscalationDao escalationDao;
    private final NotificationDao notificationDao;
    private final AuditService auditService;
    private final Clock clock;

    public EscalationStarterImpl(EscalationDao escalationDao, NotificationDao notificationDao,
                                 AuditService auditService, Clock clock) {
        this.escalationDao = escalationDao;
        this.notificationDao = notificationDao;
        this.auditService = auditService;
        this.clock = clock;
    }

    // Rows, notifications and the audit row are saved together or not at all: any exception rolls all of it back.
    //
    // The ticket row is locked first, and the rows of the people contacted are only touched by the
    // inserts further down. Module 4 takes them the other way round (the staff member's row, then
    // the ticket), so the two can meet in a deadlock. The order is kept all the same: the lock has
    // to be the first statement, because the "exists" check below is a plain read, and a plain read
    // made before the wait for the lock would not see the alert a start running at the same moment
    // has just committed. The start that loses a deadlock is repeated by EscalationServiceImpl.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void startFirstStep(long ticketId, String level, boolean verified) {
        // The row lock makes a second start for the same ticket wait until this one has finished.
        Optional<TicketUrgencyState> found = escalationDao.lockTicket(ticketId);
        if (found.isEmpty()) {
            return;
        }
        TicketUrgencyState ticket = found.get();
        boolean active = TicketStatus.OPEN.name().equals(ticket.status())
                || TicketStatus.IN_PROGRESS.name().equals(ticket.status());
        if (!active || !level.equals(ticket.urgencyLevel())) {
            // Closed in the meantime, or the event is older than what is stored now.
            return;
        }
        if (escalationDao.exists(ticketId, level)) {
            return;
        }

        Set<Long> contacts = new LinkedHashSet<>();
        escalationDao.firstOnDuty(EscalationServiceImpl.TECHNICIAN).ifPresent(contacts::add);
        if (EscalationServiceImpl.ACCESS_CRITICAL.equals(level)) {
            escalationDao.firstOnDuty(EscalationServiceImpl.ADMIN).ifPresent(contacts::add);
        }
        if (contacts.isEmpty()) {
            // Nobody on duty: an urgent ticket is never dropped, every active admin is told.
            List<Long> admins = escalationDao.activeAdmins();
            contacts.addAll(admins);
            auditService.log(null, "ESCALATION_NO_STAFF_ON_DUTY", TICKET, ticketId,
                    "level=" + level + " admins=" + admins.size(), null);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        String message = NotificationMessages.urgent(ticketId, level, verified);
        for (long contact : contacts) {
            escalationDao.insertStep(ticketId, level, EscalationServiceImpl.FIRST_STEP, contact,
                    EscalationServiceImpl.IN_APP, now);
            notificationDao.insert(contact, ticketId, message);
        }
        if (contacts.isEmpty()) {
            // Not even an active admin. The row still makes the banner show to whoever logs in as staff.
            escalationDao.insertStep(ticketId, level, EscalationServiceImpl.FIRST_STEP, null,
                    EscalationServiceImpl.IN_APP, now);
        }
        auditService.log(null, "ESCALATION_STARTED", TICKET, ticketId, "level=" + level + " verified=" + verified
                + " step=" + EscalationServiceImpl.FIRST_STEP + " channel=" + EscalationServiceImpl.IN_APP
                + " contacts=" + contacts.size(), null);
    }

    // After the attempt was rolled back, so it cannot be part of that transaction: it opens its own.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(long ticketId, String level, RuntimeException failure) {
        // The level code and a class name: no message, which could carry SQL or data.
        auditService.log(null, "ESCALATION_FAILED", TICKET, ticketId,
                "level=" + level + " error=" + failure.getClass().getSimpleName(), null);
    }
}
