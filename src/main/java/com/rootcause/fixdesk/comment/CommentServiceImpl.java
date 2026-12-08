package com.rootcause.fixdesk.comment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.function.LongSupplier;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.UnicodeText;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;
import com.rootcause.fixdesk.ticket.TicketDao;
import com.rootcause.fixdesk.ticket.TicketStatus;
import com.rootcause.fixdesk.user.UserDao;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;

/**
 * Reading the thread needs the right to open the ticket. Adding to it needs more:
 * the reporter, the assigned technician or an admin, on a ticket that is not
 * CLOSED or CANCELLED. Comment text never reaches the audit log.
 */
@Service
public class CommentServiceImpl implements CommentService {

    private static final Logger log = LoggerFactory.getLogger(CommentServiceImpl.class);

    private static final String ENTITY = "TICKET";

    /** How many comments one person may post within a minute, on all tickets together. */
    static final int MAX_PER_MINUTE = 5;
    /** How many comments of a thread are read for the ticket page. */
    static final int THREAD_LIMIT = 200;
    /** The first attempt and one more after a failure that may pass (a lost deadlock, a lock not given in time). */
    static final int MAX_ATTEMPTS = 2;

    private final TicketDao ticketDao;
    private final CommentDao commentDao;
    private final UserDao userDao;
    private final NotificationService notificationService;
    private final OwnershipChecker ownershipChecker;
    private final AuditService auditService;
    private final Clock clock;
    private final CommentAttempt commentAttempt;

    @Autowired
    public CommentServiceImpl(TicketDao ticketDao, CommentDao commentDao, UserDao userDao,
                              NotificationService notificationService, OwnershipChecker ownershipChecker,
                              AuditService auditService, Clock clock, CommentAttempt commentAttempt) {
        this.ticketDao = ticketDao;
        this.commentDao = commentDao;
        this.userDao = userDao;
        this.notificationService = notificationService;
        this.ownershipChecker = ownershipChecker;
        this.auditService = auditService;
        this.clock = clock;
        this.commentAttempt = commentAttempt;
    }

    /**
     * Without Spring, for the tests of the rules: an attempt runs as a plain call, in no
     * transaction of its own. The application is always built with the constructor above.
     */
    CommentServiceImpl(TicketDao ticketDao, CommentDao commentDao, UserDao userDao,
                       NotificationService notificationService, OwnershipChecker ownershipChecker,
                       AuditService auditService, Clock clock) {
        this(ticketDao, commentDao, userDao, notificationService, ownershipChecker, auditService, clock,
                LongSupplier::getAsLong);
    }

    @Override
    public CommentPanel panel(SessionUser viewer, long ticketId, String ip) {
        Ticket ticket = load(ticketId);
        if (!ownershipChecker.canViewTicket(viewer, ticket.reporterId(), ticket.assigneeId(), ticket.status())) {
            denied(viewer, ticketId, "comments", ip);
        }
        String reason = null;
        if (takesNoComments(ticket)) {
            reason = CommentPanel.CLOSED;
        } else if (!mayPost(viewer, ticket)) {
            // A technician looking at an unassigned OPEN ticket: reading is allowed, writing is not.
            reason = CommentPanel.NOT_YOURS;
        }
        return new CommentPanel(ticketId, commentDao.findByTicket(ticketId, THREAD_LIMIT), reason == null, reason);
    }

    // Writes nothing but the audit row of a refusal, which is kept as it is written: no transaction.
    @Override
    public void requireMayComment(SessionUser actor, long ticketId, String ip) {
        commentable(actor, ticketId, ip);
    }

    // No transaction here: each attempt is a transaction of CommentAttempt.
    //
    // An attempt holds the lock on the author's row and then inserts the notification for the other
    // person, which needs a shared lock on that person's row. Two people commenting on one ticket at
    // the same moment, or a comment and a status change of Module 4, can so wait for each other, and
    // the database ends one of the two. That attempt is rolled back as a whole and is made once more;
    // the transaction that won is finished or about to be. A refusal and a wrong text are answers,
    // not failures: they leave at once, and the audit row of a refusal is written once.
    @Override
    public long add(SessionUser actor, long ticketId, String body, String ip) {
        TransientDataAccessException failure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return commentAttempt.run(() -> addOnce(actor, ticketId, body, ip));
            } catch (TransientDataAccessException e) {
                // A lost deadlock, a lock not given in time. Ids and the exception class only.
                failure = e;
                log.warn("Attempt {} to add a comment to ticket {} failed ({})", attempt, ticketId,
                        e.getClass().getSimpleName());
            }
        }
        throw failure;
    }

    /** One attempt, inside the transaction of {@link CommentAttempt#run}. */
    private long addOnce(SessionUser actor, long ticketId, String body, String ip) {
        // The author's own row is locked before anything is read. Two posts of one person at the same
        // moment run one after the other from here, so the second counts the comment of the first.
        // The ticket and the count are read only after the wait for this lock: read before it, they
        // would be as old as the start of the wait, and would miss what the other post has saved.
        userDao.lockById(actor.id());
        Ticket ticket = commentable(actor, ticketId, ip);

        // The controller has already told the person why; this is the second lock.
        String text = UnicodeText.strip(body);
        if (text.isEmpty() || text.length() > CommentForm.BODY_MAX) {
            throw new IllegalArgumentException("The comment is missing or too long");
        }
        LocalDateTime aMinuteAgo = LocalDateTime.now(clock).minusMinutes(1);
        if (commentDao.countByUserSince(actor.id(), aMinuteAgo) >= MAX_PER_MINUTE) {
            auditService.log(actor.id(), "COMMENT_RATE_LIMITED", ENTITY, ticketId,
                    "limit=" + MAX_PER_MINUTE + "/min", ip);
            throw new CommentRefusedException(CommentRefusedException.TOO_FAST);
        }

        long commentId = commentDao.insert(ticketId, actor.id(), text);
        // The id only: the text stays in the comments table.
        auditService.log(actor.id(), "COMMENT_ADDED", ENTITY, ticketId, "comment=" + commentId, ip);
        // In this transaction: a comment and its notifications are saved together or not at all.
        notificationService.notifyComment(ticket, actor);
        return commentId;
    }

    // ---- rules ----

    /**
     * The ticket, when the actor may add to its thread now: it exists, the actor is the
     * reporter, the assigned technician or an admin, and it is not CLOSED or CANCELLED.
     */
    private Ticket commentable(SessionUser actor, long ticketId, String ip) {
        Ticket ticket = load(ticketId);
        if (!mayPost(actor, ticket)) {
            denied(actor, ticketId, "comment", ip);
        }
        if (takesNoComments(ticket)) {
            throw new CommentRefusedException(CommentRefusedException.TICKET_CLOSED);
        }
        return ticket;
    }

    /** The reporter, the assigned technician or an admin. */
    private boolean mayPost(SessionUser actor, Ticket ticket) {
        return ownershipChecker.canAccessTicket(actor, ticket.reporterId(), ticket.assigneeId());
    }

    private static boolean takesNoComments(Ticket ticket) {
        return TicketStatus.CLOSED.name().equals(ticket.status())
                || TicketStatus.CANCELLED.name().equals(ticket.status());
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
