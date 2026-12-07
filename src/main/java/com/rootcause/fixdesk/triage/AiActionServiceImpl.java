package com.rootcause.fixdesk.triage;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.security.OwnershipChecker;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Service;

@Service
public class AiActionServiceImpl implements AiActionService {

    /** How many of the newest actions are read for the page. */
    static final int RECENT_LIMIT = 100;

    private final AiActionDao aiActionDao;
    private final OwnershipChecker ownershipChecker;
    private final AuditService auditService;
    private final Clock clock;

    public AiActionServiceImpl(AiActionDao aiActionDao, OwnershipChecker ownershipChecker,
                               AuditService auditService, Clock clock) {
        this.aiActionDao = aiActionDao;
        this.ownershipChecker = ownershipChecker;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    public List<AiActionRow> visibleTo(SessionUser viewer) {
        // RoleGuard already keeps users off /ai-actions; this is the second lock.
        if (viewer == null || !viewer.isStaff()) {
            if (viewer != null) {
                // Past RoleGuard with a role this page is not for: recorded with a fixed code.
                auditService.log(viewer.id(), "ACCESS_DENIED", null, null, "ai-actions", null);
            }
            throw new ForbiddenException("Only staff see the AI actions");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        return aiActionDao.findRecent(RECENT_LIMIT).stream()
                // The same rule as the ticket page: an action is shown only with a ticket this person may open.
                .filter(action -> ownershipChecker.canViewTicket(viewer, action.reporterId(), action.assigneeId(),
                        action.ticketStatus()))
                .map(action -> new AiActionRow(action.id(), action.ticketId(), action.actionType(),
                        shownStatus(action, now), action.proposedAt(), action.expiresAt(),
                        action.approvedByName()))
                .toList();
    }

    /** A proposal nobody decided in time counts as expired, also before any job marked it so. */
    private static String shownStatus(AiActionRecord action, LocalDateTime now) {
        boolean ranOut = AiActionRow.PENDING.equals(action.status()) && action.expiresAt() != null
                && action.expiresAt().isBefore(now);
        return ranOut ? AiActionRow.EXPIRED : action.status();
    }
}
