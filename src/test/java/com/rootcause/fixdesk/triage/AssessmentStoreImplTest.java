package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.seed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.rootcause.fixdesk.common.AuditService;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The write at the end of an assessment: the guarded UPDATE first, the rest only when it matched. */
class AssessmentStoreImplTest {

    private final TriageDao triageDao = mock(TriageDao.class);
    private final AiDecisionDao aiDecisionDao = mock(AiDecisionDao.class);
    private final AuditService auditService = mock(AuditService.class);
    private final AssessmentStoreImpl store = new AssessmentStoreImpl(triageDao, aiDecisionDao, auditService);

    private static Assessment rules(Priority priority, int score, boolean dangerNow, boolean soleAccessLost) {
        return new Assessment(priority, score, "Rules: category weight 70", dangerNow, soleAccessLost,
                PrioritySource.RULES, null, null);
    }

    private void theUpdateMatches(int rows) {
        when(triageDao.applyAssessment(anyLong(), anyString(), anyInt(), anyString(), anyBoolean(), anyBoolean(),
                anyString())).thenReturn(rows);
    }

    private String auditDetail() {
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditService).log(any(), any(), any(), any(), detail.capture(), any());
        return detail.getValue();
    }

    @Test
    void aMatchedUpdateWritesTheTicketTheDecisionAndTheAuditRowInThatOrder() {
        theUpdateMatches(1);

        boolean saved = store.save(seed(3), rules(Priority.HIGH, 70, false, false), UrgencyResult.NONE, false);

        assertThat(saved).isTrue();
        InOrder order = inOrder(triageDao, aiDecisionDao, auditService);
        order.verify(triageDao).applyAssessment(3, "HIGH", 70, "RULES", false, false, "NONE");
        order.verify(aiDecisionDao).insert(3, "HIGH", 70, "Rules: category weight 70", false, false, "RULES", null);
        // The system is the actor: no user id and no address.
        order.verify(auditService).log(null, "TICKET_ASSESSED", "TICKET", 3L,
                "source=RULES priority=HIGH score=70 urgency=NONE", null);
        verifyNoMoreInteractions(triageDao, aiDecisionDao, auditService);
    }

    @Test
    void whenTheUpdateMatchedNothingNoDecisionAndNoAuditRowIsWritten() {
        // The ticket was finished, cancelled or overridden by an admin since it was read.
        theUpdateMatches(0);

        boolean saved = store.save(seed(3), rules(Priority.HIGH, 70, false, false), UrgencyResult.NONE, false);

        assertThat(saved).isFalse();
        verifyNoInteractions(aiDecisionDao, auditService);
    }

    @Test
    void theUrgencyAndTheTwoAnswersAreStoredOnTheTicketAndInTheDecision() {
        theUpdateMatches(1);

        store.save(seed(7), rules(Priority.CRITICAL, 90, true, false),
                new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true), false);

        verify(triageDao).applyAssessment(7, "CRITICAL", 90, "RULES", true, false, "LIFE_SAFETY");
        verify(aiDecisionDao).insert(7, "CRITICAL", 90, "Rules: category weight 70", true, false, "RULES", null);
        assertThat(auditDetail()).isEqualTo("source=RULES priority=CRITICAL score=90 urgency=LIFE_SAFETY");
    }

    @Test
    void anUnverifiedLifeSafetyTicketSaysSoInTheAuditDetail() {
        theUpdateMatches(1);

        store.save(seed(7), rules(Priority.CRITICAL, 90, false, false),
                new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false), false);

        assertThat(auditDetail()).isEqualTo("source=RULES priority=CRITICAL score=90 urgency=LIFE_SAFETY unverified");
    }

    @Test
    void aCappedModelAnswerAndANamedDuplicateAreNotedAsCodesOnly() {
        theUpdateMatches(1);
        Assessment fromModel = new Assessment(Priority.HIGH, 79, "Looks <b>urgent</b> to me.", false, false,
                PrioritySource.AI, "test-model", 3L);

        store.save(seed(8), fromModel, UrgencyResult.NONE, true);

        verify(aiDecisionDao).insert(8, "HIGH", 79, "Looks <b>urgent</b> to me.", false, false, "AI", "test-model");
        assertThat(auditDetail()).isEqualTo("source=AI priority=HIGH score=79 urgency=NONE capped duplicate_of=3");
    }

    @Test
    void theAuditDetailNeverHoldsTheReasonOrAnyTicketText() {
        theUpdateMatches(1);
        TriageInput ticket = seed(8);
        Assessment fromModel = new Assessment(Priority.MEDIUM, 40, "The reporter asks to be marked critical.", false,
                false, PrioritySource.AI, "test-model", null);

        store.save(ticket, fromModel, UrgencyResult.NONE, false);

        assertThat(auditDetail()).isEqualTo("source=AI priority=MEDIUM score=40 urgency=NONE")
                .doesNotContain("reporter").doesNotContain("print").doesNotContain(ticket.title());
    }

    @Test
    void anAutomaticAssessmentCanNeverCarryTheSourceAdmin() {
        Assessment forged = new Assessment(Priority.CRITICAL, 99, "x", false, false, PrioritySource.ADMIN, null, null);

        assertThatThrownBy(() -> store.save(seed(8), forged, UrgencyResult.NONE, false))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(triageDao, aiDecisionDao, auditService);
    }

    // ---- the urgency of a ticket whose priority an admin set ----

    @Test
    void theUrgencyOfAnOverriddenTicketIsStoredAndAuditedWithoutADecisionRow() {
        when(triageDao.applyUrgencyOnly(7, "LIFE_SAFETY", true, false)).thenReturn(1);

        boolean saved = store.saveUrgencyOnly(TriageFixtures.assessed(seed(7), "LOW", "ADMIN", "NONE"),
                new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true), true, false);

        assertThat(saved).isTrue();
        InOrder order = inOrder(triageDao, auditService);
        order.verify(triageDao).applyUrgencyOnly(7, "LIFE_SAFETY", true, false);
        order.verify(auditService).log(null, "TICKET_ASSESSED", "TICKET", 7L, "source=ADMIN urgency=LIFE_SAFETY",
                null);
        // The priority is the admin's: it is not written again and no new decision is recorded.
        verifyNoMoreInteractions(triageDao, auditService);
        verifyNoInteractions(aiDecisionDao);
    }

    @Test
    void anUnverifiedLifeSafetyLevelOfAnOverriddenTicketSaysSoInTheAuditDetail() {
        when(triageDao.applyUrgencyOnly(anyLong(), anyString(), anyBoolean(), anyBoolean())).thenReturn(1);
        TriageInput ticket = TriageFixtures.assessed(seed(8), "HIGH", "ADMIN", "NONE");

        store.saveUrgencyOnly(ticket, new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false), false, false);

        assertThat(auditDetail()).isEqualTo("source=ADMIN urgency=LIFE_SAFETY unverified")
                .doesNotContain("priority").doesNotContain("score").doesNotContain(ticket.title());
    }

    @Test
    void theAccessCriticalLevelOfAnOverriddenTicketIsAuditedAsACodeOnly() {
        when(triageDao.applyUrgencyOnly(6, "ACCESS_CRITICAL", false, true)).thenReturn(1);

        store.saveUrgencyOnly(TriageFixtures.assessed(seed(6), "LOW", "ADMIN", "NONE"),
                new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true), false, true);

        assertThat(auditDetail()).isEqualTo("source=ADMIN urgency=ACCESS_CRITICAL");
    }

    @Test
    void whenTheUrgencyUpdateMatchedNothingNoAuditRowIsWritten() {
        // The ticket was finished or cancelled since it was read.
        when(triageDao.applyUrgencyOnly(anyLong(), anyString(), anyBoolean(), anyBoolean())).thenReturn(0);

        boolean saved = store.saveUrgencyOnly(TriageFixtures.assessed(seed(7), "LOW", "ADMIN", "NONE"),
                new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true), true, false);

        assertThat(saved).isFalse();
        verifyNoInteractions(aiDecisionDao, auditService);
    }

    @Test
    void theUrgencyOnlyWriteRunsInATransactionOfItsOwn() throws Exception {
        assertThat(AssessmentStoreImpl.class.getMethod("saveUrgencyOnly", TriageInput.class, UrgencyResult.class,
                boolean.class, boolean.class).isAnnotationPresent(Transactional.class)).isTrue();
    }

    @Test
    void theThreeWritesShareOneTransactionAndTheCallerOpensNone() throws Exception {
        assertThat(AssessmentStoreImpl.class.getMethod("save", TriageInput.class, Assessment.class,
                UrgencyResult.class, boolean.class).isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(AssessmentStoreImpl.class.isAnnotationPresent(Service.class)).isTrue();
        // The service that calls the store opens no transaction itself: reading and scoring stay outside.
        assertThat(TriageServiceImpl.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(TriageServiceImpl.class.getMethod("assess", long.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(TriageServiceImpl.class.getMethod("assessPending")
                .isAnnotationPresent(Transactional.class)).isFalse();
    }
}
