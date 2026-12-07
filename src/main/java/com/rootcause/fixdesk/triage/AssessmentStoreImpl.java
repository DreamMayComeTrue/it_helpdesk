package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.common.AuditService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssessmentStoreImpl implements AssessmentStore {

    private static final String ENTITY = "TICKET";

    private final TriageDao triageDao;
    private final AiDecisionDao aiDecisionDao;
    private final AuditService auditService;

    public AssessmentStoreImpl(TriageDao triageDao, AiDecisionDao aiDecisionDao, AuditService auditService) {
        this.triageDao = triageDao;
        this.aiDecisionDao = aiDecisionDao;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public boolean save(TriageInput before, Assessment a, UrgencyResult u, boolean capped) {
        if (a.source() == PrioritySource.ADMIN) {
            // Only a person sets ADMIN, through the override page.
            throw new IllegalArgumentException("An automatic assessment cannot have the source ADMIN");
        }
        long ticketId = before.ticketId();
        int rows = triageDao.applyAssessment(ticketId, a.priority().name(), a.score(), a.source().name(),
                a.dangerNow(), a.soleAccessLost(), u.level().name());
        if (rows == 0) {
            // Finished, cancelled or overridden by an admin since it was read: leave no trace of this result.
            return false;
        }
        aiDecisionDao.insert(ticketId, a.priority().name(), a.score(), a.reason(), a.dangerNow(),
                a.soleAccessLost(), a.source().name(), a.modelOrNull());
        // No actor and no address: the system did this. Codes and numbers only, never the reason.
        auditService.log(null, "TICKET_ASSESSED", ENTITY, ticketId, detail(a, u, capped), null);
        return true;
    }

    @Override
    @Transactional
    public boolean saveUrgencyOnly(TriageInput before, UrgencyResult u, boolean dangerNow, boolean soleAccessLost) {
        long ticketId = before.ticketId();
        if (triageDao.applyUrgencyOnly(ticketId, u.level().name(), dangerNow, soleAccessLost) == 0) {
            // Finished or cancelled since it was read: leave no trace of this result.
            return false;
        }
        // No decision row: the priority was decided by an admin and is not decided again here.
        StringBuilder detail = new StringBuilder("source=ADMIN urgency=").append(u.level().name());
        if (u.level() == UrgencyLevel.LIFE_SAFETY && !u.verified()) {
            detail.append(" unverified");
        }
        auditService.log(null, "TICKET_ASSESSED", ENTITY, ticketId, detail.toString(), null);
        return true;
    }

    private static String detail(Assessment a, UrgencyResult u, boolean capped) {
        StringBuilder detail = new StringBuilder()
                .append("source=").append(a.source().name())
                .append(" priority=").append(a.priority().name())
                .append(" score=").append(a.score())
                .append(" urgency=").append(u.level().name());
        if (u.level() == UrgencyLevel.LIFE_SAFETY && !u.verified()) {
            detail.append(" unverified");
        }
        if (capped) {
            detail.append(" capped");
        }
        if (a.duplicateOfOrNull() != null) {
            detail.append(" duplicate_of=").append(a.duplicateOfOrNull());
        }
        return detail.toString();
    }
}
