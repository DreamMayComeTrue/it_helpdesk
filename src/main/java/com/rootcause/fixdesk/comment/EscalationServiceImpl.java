package com.rootcause.fixdesk.comment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.SessionUser;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Urgent alerts: the start, the alerts page and the acknowledgement. The start
 * itself opens no transaction: every attempt is one transaction of
 * EscalationStarter, so an attempt that lost a deadlock is rolled back as a
 * whole and can be made once more. A start that still fails is written to the
 * audit log, because the urgency event is published only once.
 */
@Service
public class EscalationServiceImpl implements EscalationService {

    private static final Logger log = LoggerFactory.getLogger(EscalationServiceImpl.class);

    private static final String TICKET = "TICKET";
    private static final String ESCALATION = "ESCALATION";

    static final String LIFE_SAFETY = "LIFE_SAFETY";
    static final String ACCESS_CRITICAL = "ACCESS_CRITICAL";
    /** The only two values ever passed to {@link EscalationDao#firstOnDuty}. */
    static final String TECHNICIAN = "TECHNICIAN";
    static final String ADMIN = "ADMIN";

    static final int FIRST_STEP = 1;
    static final String IN_APP = "IN_APP";
    /** The first attempt and one more after a failure that may pass (a lost deadlock, a lock not given in time). */
    static final int MAX_ATTEMPTS = 2;
    /** How many waiting escalation rows the alerts page shows, oldest first. */
    static final int WAITING_LIMIT = 200;
    /** How many of the newest rows that no longer wait the alerts page reads. */
    static final int RECENT_LIMIT = 100;

    private final EscalationDao escalationDao;
    private final EscalationStarter escalationStarter;
    private final AuditService auditService;
    private final Clock clock;

    public EscalationServiceImpl(EscalationDao escalationDao, EscalationStarter escalationStarter,
                                 AuditService auditService, Clock clock) {
        this.escalationDao = escalationDao;
        this.escalationStarter = escalationStarter;
        this.auditService = auditService;
        this.clock = clock;
    }

    // ---- the start, from the urgency event ----

    // No transaction here: each attempt, and the record of a failure, is a transaction of the starter.
    @Override
    public void start(long ticketId, String level, boolean verified) {
        if (!LIFE_SAFETY.equals(level) && !ACCESS_CRITICAL.equals(level)) {
            return;
        }
        RuntimeException failure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                escalationStarter.startFirstStep(ticketId, level, verified);
                return;
            } catch (TransientDataAccessException e) {
                // Rolled back as a whole. The transaction that won is finished or about to be: once more.
                failure = e;
                log.warn("Attempt {} to start the alert for ticket {} failed ({})", attempt, ticketId,
                        e.getClass().getSimpleName());
            } catch (RuntimeException e) {
                // Nothing that passes by itself: a second attempt would fail the same way.
                failure = e;
                break;
            }
        }
        // The triage sweep is not stopped by this; ids and the exception class only.
        log.error("The alert for ticket {} could not be started ({})", ticketId, failure.getClass().getSimpleName());
        try {
            escalationStarter.recordFailure(ticketId, level, failure);
        } catch (RuntimeException e) {
            log.error("The failed alert for ticket {} could not be recorded ({})", ticketId,
                    e.getClass().getSimpleName());
        }
    }

    // ---- the alerts page ----

    @Override
    public AlertsView alerts(SessionUser viewer, String ip) {
        // RoleGuard already keeps users off /alerts; this is the second lock.
        if (viewer == null || !viewer.isStaff()) {
            if (viewer != null) {
                auditService.log(viewer.id(), "ALERT_ACCESS_DENIED", ESCALATION, null, "list", ip);
            }
            throw new ForbiddenException("Only staff see the alerts");
        }
        // Two reads. The waiting rows have a limit of their own, so no number of newer rows hides one.
        List<AlertRow> waiting = escalationDao.waiting(WAITING_LIMIT);
        long moreWaiting = 0;
        if (waiting.size() >= WAITING_LIMIT) {
            // The list is full: say how many more wait rather than leave them out silently.
            moreWaiting = Math.max(0, escalationDao.countWaiting() - waiting.size());
        }
        return new AlertsView(waiting, escalationDao.recent(RECENT_LIMIT), moreWaiting);
    }

    // ---- acknowledge ----

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public AlertAck acknowledge(SessionUser actor, long escalationId, String ip) {
        if (actor == null || !actor.isStaff()) {
            if (actor != null) {
                auditService.log(actor.id(), "ALERT_ACCESS_DENIED", ESCALATION, escalationId, "ack", ip);
            }
            throw new ForbiddenException("Only staff acknowledge alerts");
        }
        EscalationRef ref = escalationDao.findById(escalationId)
                .orElseThrow(() -> new NotFoundException("Alert not found"));

        // Every waiting row of the ticket at once; a row somebody acknowledged already is not matched.
        int rows = escalationDao.acknowledgeTicket(ref.ticketId(), actor.id(), LocalDateTime.now(clock));
        if (rows > 0) {
            auditService.log(actor.id(), "ALERT_ACKNOWLEDGED", TICKET, ref.ticketId(),
                    "escalation=" + escalationId + " rows=" + rows, ip);
        }
        return new AlertAck(ref.ticketId(), rows);
    }
}
