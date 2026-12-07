package com.rootcause.fixdesk.triage;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.rootcause.fixdesk.ticket.TicketStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Works out the priority and the urgency of a ticket and hands the result to
 * AssessmentStore. The rule-based result always exists; a model's answer is used
 * only when AiAssessor returns one, and the two-key rule, the floors and the cap
 * below apply to it all the same.
 *
 * <p>This class opens no transaction: reading, a possible model call and the
 * calculation happen first, and only the short write at the end is transactional.
 */
@Service
public class TriageServiceImpl implements TriageService {

    private static final Logger log = LoggerFactory.getLogger(TriageServiceImpl.class);

    private static final int REASON_MAX = 200;
    static final String LIFE_SAFETY_VERIFIED = "Life safety: the reporter ticked in danger, and the text agrees.";
    static final String LIFE_SAFETY_UNVERIFIED = "Life safety (unverified): the reporter ticked in danger.";
    static final String ACCESS_CRITICAL_NOTE = "Access critical: no other way to reach the place.";
    static final String CAPPED_NOTE = "Limited to one level above the rules.";

    private final TriageDao triageDao;
    private final RuleScorer ruleScorer;
    private final UrgencyEvaluator urgencyEvaluator;
    private final AiAssessor aiAssessor;
    private final AssessmentStore assessmentStore;
    private final TriageProperties properties;
    private final ApplicationEventPublisher events;

    /** How often one call runs a ticket again because a request arrived while it was being assessed. */
    static final int MAX_REPEATS = 3;

    /** Tickets being assessed right now, so the listener and the sweep never work on the same one at once. */
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    /** Tickets for which an assessment was asked for while one was running: they are assessed once more. */
    private final Set<Long> changedMeanwhile = ConcurrentHashMap.newKeySet();

    public TriageServiceImpl(TriageDao triageDao, RuleScorer ruleScorer, UrgencyEvaluator urgencyEvaluator,
                             AiAssessor aiAssessor, AssessmentStore assessmentStore, TriageProperties properties,
                             ApplicationEventPublisher events) {
        this.triageDao = triageDao;
        this.ruleScorer = ruleScorer;
        this.urgencyEvaluator = urgencyEvaluator;
        this.aiAssessor = aiAssessor;
        this.assessmentStore = assessmentStore;
        this.properties = properties;
        this.events = events;
    }

    @Override
    public void assess(long ticketId) {
        assessOne(ticketId);
    }

    @Override
    public int assessPending() {
        List<Long> ids;
        try {
            ids = triageDao.findPendingIds(properties.sweep().batchSize());
        } catch (RuntimeException e) {
            // The class name only: a message could carry SQL or data.
            log.error("The tickets that wait for an assessment could not be read ({})",
                    e.getClass().getSimpleName());
            return 0;
        }
        int assessed = 0;
        for (long ticketId : ids) {
            if (assessOne(ticketId)) {
                assessed++;
            }
        }
        return assessed;
    }

    /**
     * One assessment at a time for each ticket. A request that arrives while the ticket
     * is being assessed does not run itself: it leaves a mark, and the running assessment
     * runs once more when it is done, because what it read may be older than the change
     * that caused the request.
     *
     * @return true when an assessment was stored
     */
    private boolean assessOne(long ticketId) {
        boolean stored = false;
        for (int run = 0; run <= MAX_REPEATS; run++) {
            if (!inFlight.add(ticketId)) {
                changedMeanwhile.add(ticketId);
                if (inFlight.contains(ticketId)) {
                    // Still running: it finds the mark when it is done.
                    return stored;
                }
                // It finished in this very moment and may have missed the mark: run here instead.
                continue;
            }
            try {
                // Whatever asked for an assessment up to now is covered by the read that follows.
                changedMeanwhile.remove(ticketId);
                stored |= assessSafely(ticketId);
            } finally {
                inFlight.remove(ticketId);
            }
            if (!changedMeanwhile.remove(ticketId)) {
                return stored;
            }
        }
        // A limit, so that a ticket that keeps changing can never hold a thread for ever.
        log.warn("Ticket {} kept changing while it was assessed; it was not assessed another time", ticketId);
        return stored;
    }

    private boolean assessSafely(long ticketId) {
        try {
            return assessAndStore(ticketId);
        } catch (RuntimeException e) {
            // The ticket keeps what it had (PENDING for a new one); the sweep comes back to it.
            // The id and the class name only: no ticket text and no exception message.
            log.error("Assessment of ticket {} failed ({})", ticketId, e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean assessAndStore(long ticketId) {
        TriageInput in = triageDao.findForAssessment(ticketId).orElse(null);
        if (in == null || !isActive(in.status())) {
            // Gone, finished or cancelled: nothing to assess.
            return false;
        }
        if (setByAdmin(in)) {
            return assessUrgencyOnly(in);
        }

        Assessment rules = ruleScorer.score(in);
        Assessment chosen = fromModel(in).orElse(rules);

        // Urgency: the two-key rule, and never lower than what the ticket already has.
        UrgencyResult computed = urgencyEvaluator.evaluate(in, chosen.dangerNow(), chosen.soleAccessLost());
        UrgencyLevel current = UrgencyLevel.of(in.urgencyLevel());
        UrgencyLevel level = UrgencyLevel.max(current, computed.level());
        boolean verified = verified(level, chosen.dangerNow());

        // Floors for an urgent ticket; a cap for a model's answer on one that is not urgent.
        TriageProperties.Bands bands = properties.bands();
        Priority priority = chosen.priority();
        int score = chosen.score();
        boolean capped = false;
        String note = null;
        if (level == UrgencyLevel.LIFE_SAFETY) {
            priority = Priority.CRITICAL;
            score = Math.max(score, properties.urgency().lifeSafetyMinScore());
            note = verified ? LIFE_SAFETY_VERIFIED : LIFE_SAFETY_UNVERIFIED;
        } else if (level == UrgencyLevel.ACCESS_CRITICAL) {
            if (priority.isBelow(Priority.HIGH)) {
                priority = Priority.HIGH;
            }
            score = Math.max(score, bands.high());
            note = ACCESS_CRITICAL_NOTE;
        } else if (chosen.source() == PrioritySource.AI) {
            Priority ceiling = rules.priority().oneBandAbove();
            if (ceiling.isBelow(priority)) {
                priority = ceiling;
                capped = true;
                note = CAPPED_NOTE;
            }
        }
        // The stored score always lies inside the band of the stored priority.
        int[] range = RuleScorer.bandRange(priority, bands);
        score = Math.max(range[0], Math.min(range[1], score));

        Assessment result = new Assessment(priority, score, withNote(chosen.reason(), note), chosen.dangerNow(),
                chosen.soleAccessLost(), chosen.source(), chosen.modelOrNull(), chosen.duplicateOfOrNull());
        boolean saved = assessmentStore.save(in, result, new UrgencyResult(level, verified), capped);
        if (!saved) {
            // Finished, cancelled, or overridden by an admin while this assessment ran. After an
            // override the urgency is still owed: no later run would come back to this ticket.
            TriageInput now = triageDao.findForAssessment(ticketId).orElse(null);
            return now != null && isActive(now.status()) && setByAdmin(now) && assessUrgencyOnly(now);
        }
        if (level.rank() > current.rank()) {
            // Committed by now. Ids and codes only.
            events.publishEvent(new TicketUrgencyRaisedEvent(ticketId, level.name(), verified));
        }
        return true;
    }

    /**
     * A ticket whose priority an admin set keeps that priority, its score and its source.
     * Its urgency is still worked out, by the rules alone, so the reporter's "in danger"
     * and a critical location are never lost behind an override. Nothing is written when
     * neither the level nor one of the two answers would change.
     *
     * @return true when the urgency was stored
     */
    private boolean assessUrgencyOnly(TriageInput in) {
        Assessment rules = ruleScorer.score(in);
        UrgencyResult computed = urgencyEvaluator.evaluate(in, rules.dangerNow(), rules.soleAccessLost());
        UrgencyLevel current = UrgencyLevel.of(in.urgencyLevel());
        // Never lower than what the ticket already has.
        UrgencyLevel level = UrgencyLevel.max(current, computed.level());
        boolean verified = verified(level, rules.dangerNow());

        UrgencyFlags stored = triageDao.findUrgencyFlags(in.ticketId()).orElse(null);
        if (stored == null) {
            return false;
        }
        boolean sameAnswers = Boolean.valueOf(rules.dangerNow()).equals(stored.dangerNow())
                && Boolean.valueOf(rules.soleAccessLost()).equals(stored.soleAccessLost());
        if (level == current && sameAnswers) {
            return false;
        }
        boolean saved = assessmentStore.saveUrgencyOnly(in, new UrgencyResult(level, verified), rules.dangerNow(),
                rules.soleAccessLost());
        if (saved && level.rank() > current.rank()) {
            events.publishEvent(new TicketUrgencyRaisedEvent(in.ticketId(), level.name(), verified));
        }
        return saved;
    }

    private static boolean setByAdmin(TriageInput in) {
        return PrioritySource.ADMIN.name().equals(in.prioritySource());
    }

    /** Life safety is verified when the text agrees with the reporter; access critical always is. */
    private static boolean verified(UrgencyLevel level, boolean dangerNow) {
        return switch (level) {
            case LIFE_SAFETY -> dangerNow;
            case ACCESS_CRITICAL -> true;
            case NONE -> false;
        };
    }

    /**
     * What the model made of the ticket, or empty for the rules result: when no model
     * is used, when it has no valid answer, and when asking it failed in any way.
     */
    private Optional<Assessment> fromModel(TriageInput in) {
        try {
            List<OpenTicketRef> open = aiAssessor.usesOpenTickets()
                    ? triageDao.findOpenForDuplicateCheck(in.ticketId(), properties.prompt().maxOpenTickets())
                    : List.of();
            Optional<Assessment> answer = aiAssessor.assess(in, open);
            if (answer == null) {
                return Optional.empty();
            }
            return answer.filter(a -> a.priority() != null && a.source() == PrioritySource.AI);
        } catch (RuntimeException e) {
            log.warn("No model assessment for ticket {} ({}); the rules are used", in.ticketId(),
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static boolean isActive(String status) {
        return TicketStatus.OPEN.name().equals(status) || TicketStatus.IN_PROGRESS.name().equals(status);
    }

    /** The reason with one fixed sentence about the urgency or the cap added, inside the column size. */
    private static String withNote(String reason, String note) {
        String text = reason == null ? "" : reason.strip();
        if (note != null) {
            if (text.isEmpty()) {
                text = note;
            } else {
                text = text + (text.endsWith(".") ? " " : ". ") + note;
            }
        }
        return JdbcAiDecisionDao.cut(text, REASON_MAX);
    }
}
