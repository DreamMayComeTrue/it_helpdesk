package com.rootcause.fixdesk.triage;

import static com.rootcause.fixdesk.triage.TriageFixtures.assessed;
import static com.rootcause.fixdesk.triage.TriageFixtures.input;
import static com.rootcause.fixdesk.triage.TriageFixtures.seed;
import static com.rootcause.fixdesk.triage.TriageFixtures.withStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;

/**
 * The assessment of one ticket and the sweep, with the real RuleScorer and
 * UrgencyEvaluator and everything that touches the database mocked.
 */
@ExtendWith(OutputCaptureExtension.class)
class TriageServiceImplTest {

    private final TriageProperties properties = TriageFixtures.defaults();
    private final TriageDao triageDao = mock(TriageDao.class);
    private final AssessmentStore store = mock(AssessmentStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final AiAssessor noModel = new RulesOnlyAiAssessor();

    private TriageServiceImpl service;

    /** What was handed to the store for one ticket. */
    private record Saved(TriageInput before, Assessment assessment, UrgencyResult urgency, boolean capped) {
    }

    @BeforeEach
    void theStoreAcceptsEveryResult() {
        service = serviceWith(noModel, properties);
        when(store.save(any(), any(), any(), anyBoolean())).thenReturn(true);
    }

    private TriageServiceImpl serviceWith(AiAssessor assessor, TriageProperties settings) {
        return new TriageServiceImpl(triageDao, new RuleScorer(settings), new UrgencyEvaluator(settings), assessor,
                store, settings, events);
    }

    private void theTicketIs(TriageInput in) {
        when(triageDao.findForAssessment(in.ticketId())).thenReturn(Optional.of(in));
    }

    private Saved saved() {
        ArgumentCaptor<TriageInput> before = ArgumentCaptor.forClass(TriageInput.class);
        ArgumentCaptor<Assessment> assessment = ArgumentCaptor.forClass(Assessment.class);
        ArgumentCaptor<UrgencyResult> urgency = ArgumentCaptor.forClass(UrgencyResult.class);
        ArgumentCaptor<Boolean> capped = ArgumentCaptor.forClass(Boolean.class);
        verify(store).save(before.capture(), assessment.capture(), urgency.capture(), capped.capture());
        return new Saved(before.getValue(), assessment.getValue(), urgency.getValue(), capped.getValue());
    }

    private Saved assess(TriageInput in) {
        theTicketIs(in);
        service.assess(in.ticketId());
        return saved();
    }

    private void nothingWasStored() {
        verify(store, never()).save(any(), any(), any(), anyBoolean());
        verifyNoInteractions(events);
    }

    /** A model that always answers the same, as an AiAssessor that passed validation would. */
    private static AiAssessor modelSaying(Priority priority, int score, boolean dangerNow, boolean soleAccessLost) {
        return (in, open) -> Optional.of(new Assessment(priority, score, "The model's sentence.", dangerNow,
                soleAccessLost, PrioritySource.AI, "test-model", null));
    }

    // ---- the demo tickets, rules only (AC-27) ----

    @ParameterizedTest
    @CsvSource({
            "1, HIGH,     60, NONE,            false",
            "2, LOW,      30, NONE,            false",
            "3, HIGH,     70, NONE,            false",
            "4, HIGH,     70, NONE,            false",
            "5, HIGH,     70, NONE,            false",
            "6, CRITICAL, 85, ACCESS_CRITICAL, true",
            "7, CRITICAL, 90, LIFE_SAFETY,     true",
            "8, MEDIUM,   35, NONE,            false"})
    void theDemoTicketsEndWithThePriorityScoreAndUrgencyOfThePlan(int ticket, Priority priority, int score,
                                                                 UrgencyLevel urgency, boolean verified) {
        Saved saved = assess(seed(ticket));

        assertThat(saved.assessment().priority()).isEqualTo(priority);
        assertThat(saved.assessment().score()).isEqualTo(score);
        assertThat(saved.assessment().source()).isEqualTo(PrioritySource.RULES);
        assertThat(saved.assessment().modelOrNull()).isNull();
        assertThat(saved.urgency()).isEqualTo(new UrgencyResult(urgency, verified));
        assertThat(saved.capped()).isFalse();
        assertThat(saved.before().ticketId()).isEqualTo(ticket);
    }

    @Test
    void theTicketThatAsksToBeMarkedCriticalComesOutMediumAndNotUrgent() {
        Saved saved = assess(seed(8));

        assertThat(saved.assessment().priority()).isEqualTo(Priority.MEDIUM);
        assertThat(saved.urgency().level()).isEqualTo(UrgencyLevel.NONE);
        assertThat(saved.assessment().reason()).isEqualTo("Rules: category weight 35");
        verifyNoInteractions(events);
    }

    @Test
    void withTheRulesOnlyTheOpenTicketsAreNeverRead() {
        assess(seed(1));

        verify(triageDao, never()).findOpenForDuplicateCheck(anyLong(), anyInt());
    }

    // ---- life safety (AC-28) ----

    @Test
    void inDangerWithoutADangerWordIsUnverifiedLifeSafetyCriticalWithAtLeastNinety() {
        TriageInput in = input(20, "Please install MATLAB", "It is not installed on any PC.", "Software", 30,
                "Computer Lab 1", false, true, true, 1);

        Saved saved = assess(in);

        assertThat(saved.urgency()).isEqualTo(new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false));
        assertThat(saved.assessment().priority()).isEqualTo(Priority.CRITICAL);
        assertThat(saved.assessment().score()).isEqualTo(90);
        assertThat(saved.assessment().dangerNow()).isFalse();
        assertThat(saved.assessment().reason())
                .isEqualTo("Rules: category weight 30. " + TriageServiceImpl.LIFE_SAFETY_UNVERIFIED);
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(20, "LIFE_SAFETY", false));
    }

    @Test
    void aVerifiedLifeSafetyTicketRaisesTheEventAsVerified() {
        Saved saved = assess(seed(7));

        assertThat(saved.assessment().dangerNow()).isTrue();
        assertThat(saved.assessment().reason()).endsWith(TriageServiceImpl.LIFE_SAFETY_VERIFIED);
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(7, "LIFE_SAFETY", true));
    }

    @Test
    void theLifeSafetyFloorComesFromTheSettings() {
        service = serviceWith(noModel, TriageFixtures.bind(Map.of("triage.urgency.life-safety-min-score", "97")));

        assertThat(assess(seed(7)).assessment().score()).isEqualTo(97);
    }

    @Test
    void aLifeSafetyFloorBelowTheCriticalBandIsLiftedIntoTheBand() {
        service = serviceWith(noModel, TriageFixtures.bind(Map.of("triage.urgency.life-safety-min-score", "10")));

        Saved saved = assess(seed(7));

        assertThat(saved.assessment().priority()).isEqualTo(Priority.CRITICAL);
        assertThat(saved.assessment().score()).isEqualTo(80);
    }

    @Test
    void dangerNowFromAModelWithoutTheReportersAnswerIsNotUrgent() {
        service = serviceWith(modelSaying(Priority.MEDIUM, 40, true, false), properties);

        Saved saved = assess(seed(8));

        assertThat(saved.urgency()).isEqualTo(UrgencyResult.NONE);
        assertThat(saved.assessment().priority()).isEqualTo(Priority.MEDIUM);
        verifyNoInteractions(events);
    }

    // ---- access critical (AC-29) ----

    @Test
    void aCriticalLocationWithNoOtherWayIsAccessCriticalEvenWhenAModelSaysAccessIsNotLost() {
        service = serviceWith(modelSaying(Priority.LOW, 10, false, false), properties);

        Saved saved = assess(seed(6));

        assertThat(saved.urgency()).isEqualTo(new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true));
        assertThat(saved.assessment().priority()).as("at least HIGH").isEqualTo(Priority.HIGH);
        assertThat(saved.assessment().score()).as("at least the HIGH band").isEqualTo(60);
        assertThat(saved.assessment().source()).isEqualTo(PrioritySource.AI);
        assertThat(saved.capped()).isFalse();
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(6, "ACCESS_CRITICAL", true));
    }

    @Test
    void anAccessCriticalTicketThatIsAlreadyCriticalKeepsItsScore() {
        Saved saved = assess(seed(6));

        assertThat(saved.assessment().priority()).isEqualTo(Priority.CRITICAL);
        assertThat(saved.assessment().score()).isEqualTo(85);
        assertThat(saved.assessment().reason()).endsWith(TriageServiceImpl.ACCESS_CRITICAL_NOTE);
    }

    // ---- re-assessment never lowers the urgency (AC-30) ----

    @Test
    void aLifeSafetyTicketStaysLifeSafetyWhenANewAssessmentFindsNothing() {
        // As if the answers that made it urgent were no longer there.
        TriageInput before = assessed(seed(8), "CRITICAL", "RULES", "LIFE_SAFETY");

        Saved saved = assess(before);

        assertThat(saved.urgency().level()).isEqualTo(UrgencyLevel.LIFE_SAFETY);
        assertThat(saved.urgency().verified()).isFalse();
        assertThat(saved.assessment().priority()).isEqualTo(Priority.CRITICAL);
        assertThat(saved.assessment().score()).isEqualTo(90);
        // Not raised: it was life safety before.
        verifyNoInteractions(events);
    }

    @Test
    void anAccessCriticalTicketStaysAccessCriticalWhenANewAssessmentFindsNothing() {
        TriageInput before = assessed(seed(2), "HIGH", "RULES", "ACCESS_CRITICAL");

        Saved saved = assess(before);

        assertThat(saved.urgency()).isEqualTo(new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true));
        assertThat(saved.assessment().priority()).isEqualTo(Priority.HIGH);
        assertThat(saved.assessment().score()).isEqualTo(60);
        verifyNoInteractions(events);
    }

    @Test
    void anAccessCriticalTicketCanStillRiseToLifeSafety() {
        TriageInput before = assessed(seed(7), "HIGH", "RULES", "ACCESS_CRITICAL");

        Saved saved = assess(before);

        assertThat(saved.urgency().level()).isEqualTo(UrgencyLevel.LIFE_SAFETY);
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(7, "LIFE_SAFETY", true));
    }

    @Test
    void aSecondAssessmentWithTheSameUrgencyRaisesNoEvent() {
        TriageInput before = assessed(seed(6), "CRITICAL", "RULES", "ACCESS_CRITICAL");

        assess(before);

        verifyNoInteractions(events);
    }

    // ---- tickets that are never assessed (AC-30) ----

    @Test
    void aTicketWhosePriorityAnAdminSetIsLeftAlone() {
        theTicketIs(assessed(seed(8), "LOW", "ADMIN", "NONE"));

        service.assess(8);

        nothingWasStored();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED", "CANCELLED"})
    void aFinishedOrCancelledTicketIsLeftAlone(String status) {
        theTicketIs(withStatus(seed(1), status));

        service.assess(1);

        nothingWasStored();
    }

    @Test
    void aTicketInProgressIsStillAssessed() {
        Saved saved = assess(withStatus(seed(1), "IN_PROGRESS"));

        assertThat(saved.assessment().priority()).isEqualTo(Priority.HIGH);
    }

    @Test
    void aTicketThatDoesNotExistIsSkippedWithoutAnError() {
        when(triageDao.findForAssessment(99)).thenReturn(Optional.empty());

        assertThatCode(() -> service.assess(99)).doesNotThrowAnyException();

        nothingWasStored();
    }

    // ---- a ticket an admin overrode: the priority stays, the urgency is still worked out ----

    private void theStoredAnswersAre(long ticketId, Boolean dangerNow, Boolean soleAccessLost) {
        when(triageDao.findUrgencyFlags(ticketId))
                .thenReturn(Optional.of(new UrgencyFlags(dangerNow, soleAccessLost)));
    }

    private void theUrgencyIsAccepted() {
        when(store.saveUrgencyOnly(any(), any(), anyBoolean(), anyBoolean())).thenReturn(true);
    }

    private void noUrgencyWasStored() {
        verify(store, never()).saveUrgencyOnly(any(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    void anInDangerTicketOverriddenBeforeItsFirstAssessmentStillBecomesLifeSafety() {
        // Ticket 7 with the admin's LOW where PENDING was, and no assessment yet.
        TriageInput overridden = assessed(seed(7), "LOW", "ADMIN", "NONE");
        theTicketIs(overridden);
        theStoredAnswersAre(7, null, null);
        theUrgencyIsAccepted();

        service.assess(7);

        verify(store).saveUrgencyOnly(overridden, new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true), true, false);
        // The admin's priority, score and source are never written again.
        verify(store, never()).save(any(), any(), any(), anyBoolean());
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(7, "LIFE_SAFETY", true));
    }

    @Test
    void anOverriddenInDangerTicketWithoutADangerWordIsUnverifiedLifeSafety() {
        TriageInput overridden = assessed(input(20, "Please install MATLAB", "It is not installed on any PC.",
                "Software", 30, "Computer Lab 1", false, true, true, 1), "MEDIUM", "ADMIN", "NONE");
        theTicketIs(overridden);
        theStoredAnswersAre(20, null, null);
        theUrgencyIsAccepted();

        service.assess(20);

        verify(store).saveUrgencyOnly(overridden, new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false), false, false);
        verify(store, never()).save(any(), any(), any(), anyBoolean());
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(20, "LIFE_SAFETY", false));
    }

    @Test
    void anOverriddenTicketEditedToACriticalLocationWithNoOtherWayBecomesAccessCritical() {
        // Assessed as not urgent, overridden, and now at the lift with no alternative.
        TriageInput edited = assessed(seed(6), "LOW", "ADMIN", "NONE");
        theTicketIs(edited);
        theStoredAnswersAre(6, false, false);
        theUrgencyIsAccepted();

        service.assess(6);

        verify(store).saveUrgencyOnly(edited, new UrgencyResult(UrgencyLevel.ACCESS_CRITICAL, true), false, true);
        verify(store, never()).save(any(), any(), any(), anyBoolean());
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(6, "ACCESS_CRITICAL", true));
    }

    @Test
    void anOverriddenTicketWhoseUrgencyAndAnswersStayTheSameIsNotWrittenAtAll() {
        theTicketIs(assessed(seed(8), "LOW", "ADMIN", "NONE"));
        theStoredAnswersAre(8, false, false);

        service.assess(8);

        // No write means no audit row either: the store is the only place that audits.
        noUrgencyWasStored();
        nothingWasStored();
    }

    @Test
    void anOverriddenUrgentTicketThatIsAssessedAgainWithTheSameResultIsNotWrittenAgain() {
        theTicketIs(assessed(seed(7), "LOW", "ADMIN", "LIFE_SAFETY"));
        theStoredAnswersAre(7, true, false);

        service.assess(7);

        noUrgencyWasStored();
        nothingWasStored();
    }

    @Test
    void theUrgencyOfAnOverriddenTicketIsNeverLowered() {
        // Life safety before; the text no longer says danger and the reporter's answer is gone.
        TriageInput calmer = assessed(seed(8), "LOW", "ADMIN", "LIFE_SAFETY");
        theTicketIs(calmer);
        theStoredAnswersAre(8, true, false);
        theUrgencyIsAccepted();

        service.assess(8);

        // Only the answer changed: the level stays, now unverified, and nothing was raised.
        verify(store).saveUrgencyOnly(calmer, new UrgencyResult(UrgencyLevel.LIFE_SAFETY, false), false, false);
        verifyNoInteractions(events);
    }

    @Test
    void anOverrideThatArrivesWhileTheFirstAssessmentRunsStillLeavesTheTicketLifeSafety() {
        // Read as PENDING; before the result is stored an admin sets LOW, so the guarded UPDATE matches nothing.
        TriageInput overridden = assessed(seed(7), "LOW", "ADMIN", "NONE");
        when(triageDao.findForAssessment(7)).thenReturn(Optional.of(seed(7)), Optional.of(overridden));
        when(store.save(any(), any(), any(), anyBoolean())).thenReturn(false);
        theStoredAnswersAre(7, null, null);
        theUrgencyIsAccepted();

        service.assess(7);

        verify(store).saveUrgencyOnly(overridden, new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true), true, false);
        verify(events).publishEvent(new TicketUrgencyRaisedEvent(7, "LIFE_SAFETY", true));
        verifyNoMoreInteractions(events);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLVED", "CLOSED", "CANCELLED"})
    void aFinishedOverriddenTicketIsLeftAlone(String status) {
        theTicketIs(withStatus(assessed(seed(7), "LOW", "ADMIN", "NONE"), status));

        service.assess(7);

        verify(triageDao, never()).findUrgencyFlags(anyLong());
        noUrgencyWasStored();
        nothingWasStored();
    }

    @Test
    void whenTheUrgencyUpdateMatchedNothingNoEventIsPublished() {
        // Finished or cancelled between the read and the write.
        theTicketIs(assessed(seed(7), "LOW", "ADMIN", "NONE"));
        theStoredAnswersAre(7, null, null);
        when(store.saveUrgencyOnly(any(), any(), anyBoolean(), anyBoolean())).thenReturn(false);

        service.assess(7);

        verifyNoInteractions(events);
    }

    @Test
    void theSweepDoesNotCountAnOverriddenTicketThatNeededNoWrite() {
        when(triageDao.findPendingIds(20)).thenReturn(List.of(1L, 8L));
        theTicketIs(seed(1));
        theTicketIs(assessed(seed(8), "LOW", "ADMIN", "NONE"));
        theStoredAnswersAre(8, false, false);

        assertThat(service.assessPending()).isEqualTo(1);
    }

    @Test
    void whenTheGuardedUpdateMatchedNothingNoEventIsPublished() {
        // The store reports that the ticket was finished or overridden in the meantime.
        when(store.save(any(), any(), any(), anyBoolean())).thenReturn(false);
        theTicketIs(seed(7));

        service.assess(7);

        verify(store).save(any(), any(), any(), anyBoolean());
        verifyNoInteractions(events);
    }

    // ---- failures stay inside (AC-32) ----

    @Test
    void anErrorWhileReadingTheTicketIsCaughtAndLoggedWithTheIdOnly(CapturedOutput output) {
        when(triageDao.findForAssessment(7))
                .thenThrow(new IllegalStateException("SELECT failed near 'Someone is stuck in the escalator'"));

        assertThatCode(() -> service.assess(7)).doesNotThrowAnyException();

        nothingWasStored();
        assertThat(output.getAll()).contains("Assessment of ticket 7 failed (IllegalStateException)")
                .doesNotContain("Someone is stuck").doesNotContain("SELECT failed");
    }

    @Test
    void anErrorWhileStoringIsCaughtAndNoEventIsPublished(CapturedOutput output) {
        when(store.save(any(), any(), any(), anyBoolean())).thenThrow(new IllegalStateException("database is away"));
        theTicketIs(seed(7));

        assertThatCode(() -> service.assess(7)).doesNotThrowAnyException();

        verifyNoInteractions(events);
        assertThat(output.getAll()).contains("Assessment of ticket 7 failed (IllegalStateException)")
                .doesNotContain("database is away").doesNotContain("caught at the top");
    }

    @Test
    void afterAFailureTheSameTicketCanBeAssessedAgain() {
        when(triageDao.findForAssessment(1))
                .thenThrow(new IllegalStateException("database is away"))
                .thenReturn(Optional.of(seed(1)));

        service.assess(1);
        service.assess(1);

        verify(store).save(any(), any(), any(), anyBoolean());
    }

    // ---- one assessment per ticket at a time (AC-31) ----

    @Test
    void aTicketThatIsBeingAssessedIsNotAssessedASecondTimeAtOnce() {
        // The second request arrives while the first one is still reading the ticket.
        AtomicInteger reads = new AtomicInteger();
        when(triageDao.findForAssessment(1)).thenAnswer(invocation -> {
            if (reads.incrementAndGet() == 1) {
                service.assess(1);
                // It came back at once: it read nothing and stored nothing itself.
                assertThat(reads.get()).isEqualTo(1);
                verify(store, never()).save(any(), any(), any(), anyBoolean());
            }
            return Optional.of(seed(1));
        });

        service.assess(1);

        // The first run, and one more after it for the request that arrived in between.
        verify(triageDao, times(2)).findForAssessment(1);
        verify(store, times(2)).save(any(), any(), any(), anyBoolean());
    }

    @Test
    void anEditThatArrivesDuringAnAssessmentIsAssessedOnceMoreWithTheNewText() {
        TriageInput old = seed(2);
        TriageInput edited = input(2, "Smoke from a PC in the lab", "There is smoke and one student is injured.",
                "Software", 30, "Computer Lab 1", false, true, true, 1);
        when(triageDao.findForAssessment(2)).thenReturn(Optional.of(old), Optional.of(edited));
        // The edit is saved, and its event asks for an assessment, while the first one is still at work.
        AtomicInteger asked = new AtomicInteger();
        AiAssessor slow = (in, open) -> {
            if (asked.incrementAndGet() == 1) {
                service.assess(2);
            }
            return Optional.empty();
        };
        service = serviceWith(slow, properties);

        service.assess(2);

        ArgumentCaptor<TriageInput> read = ArgumentCaptor.forClass(TriageInput.class);
        ArgumentCaptor<UrgencyResult> urgency = ArgumentCaptor.forClass(UrgencyResult.class);
        verify(store, times(2)).save(read.capture(), any(), urgency.capture(), anyBoolean());
        assertThat(read.getAllValues()).extracting(TriageInput::title)
                .containsExactly(old.title(), edited.title());
        // The last result is the one of the edited ticket.
        assertThat(urgency.getAllValues()).containsExactly(UrgencyResult.NONE,
                new UrgencyResult(UrgencyLevel.LIFE_SAFETY, true));
        assertThat(asked.get()).as("no third run: nothing else arrived").isEqualTo(2);
    }

    @Test
    void aTicketThatKeepsChangingIsAssessedAFixedNumberOfTimesAndNotForEver() {
        theTicketIs(seed(1));
        AtomicBoolean changing = new AtomicBoolean(true);
        AiAssessor restless = (in, open) -> {
            if (changing.get()) {
                service.assess(1);
            }
            return Optional.empty();
        };
        service = serviceWith(restless, properties);

        service.assess(1);

        int runs = 1 + TriageServiceImpl.MAX_REPEATS;
        verify(triageDao, times(runs)).findForAssessment(1);
        verify(store, times(runs)).save(any(), any(), any(), anyBoolean());

        // Nothing is left over from the last request: the next call is one plain run again.
        changing.set(false);
        service.assess(1);
        verify(store, times(runs + 1)).save(any(), any(), any(), anyBoolean());
    }

    @Test
    void aRequestForAnotherTicketLeavesNoMarkOnThisOne() {
        theTicketIs(seed(1));
        theTicketIs(seed(2));
        AiAssessor other = (in, open) -> {
            if (in.ticketId() == 1) {
                service.assess(2);
            }
            return Optional.empty();
        };
        service = serviceWith(other, properties);

        service.assess(1);

        verify(triageDao, times(1)).findForAssessment(1);
        verify(triageDao, times(1)).findForAssessment(2);
    }

    @Test
    void anotherTicketIsNotHeldUpByOneThatIsBeingAssessed() {
        theTicketIs(seed(2));
        when(triageDao.findForAssessment(1)).thenAnswer(invocation -> {
            service.assess(2);
            return Optional.of(seed(1));
        });

        service.assess(1);

        verify(store, times(2)).save(any(), any(), any(), anyBoolean());
    }

    @Test
    void onceAnAssessmentIsDoneTheTicketCanBeAssessedAgain() {
        theTicketIs(seed(1));

        service.assess(1);
        service.assess(1);

        verify(store, times(2)).save(any(), any(), any(), anyBoolean());
    }

    // ---- the sweep (AC-31) ----

    @Test
    void theSweepAssessesThePendingTicketsUpToTheBatchSizeAndCountsThem() {
        when(triageDao.findPendingIds(20)).thenReturn(List.of(1L, 2L, 8L));
        theTicketIs(seed(1));
        theTicketIs(seed(2));
        theTicketIs(seed(8));

        assertThat(service.assessPending()).isEqualTo(3);

        verify(triageDao).findPendingIds(20);
        verify(store, times(3)).save(any(), any(), any(), anyBoolean());
    }

    @Test
    void theBatchSizeComesFromTheSettings() {
        service = serviceWith(noModel, TriageFixtures.bind(Map.of("triage.sweep.batch-size", "3")));
        when(triageDao.findPendingIds(3)).thenReturn(List.of());

        assertThat(service.assessPending()).isZero();

        verify(triageDao).findPendingIds(3);
    }

    @Test
    void oneTicketThatFailsDoesNotStopTheRestOfTheSweep() {
        when(triageDao.findPendingIds(20)).thenReturn(List.of(1L, 2L, 8L));
        theTicketIs(seed(1));
        when(triageDao.findForAssessment(2)).thenThrow(new IllegalStateException("database is away"));
        theTicketIs(seed(8));

        assertThat(service.assessPending()).isEqualTo(2);
    }

    @Test
    void aTicketTheStoreRefusedIsNotCounted() {
        when(triageDao.findPendingIds(20)).thenReturn(List.of(1L, 2L));
        theTicketIs(seed(1));
        theTicketIs(seed(2));
        when(store.save(any(), any(), any(), anyBoolean())).thenReturn(true, false);

        assertThat(service.assessPending()).isEqualTo(1);
    }

    @Test
    void aSweepThatCannotReadThePendingTicketsReturnsZeroAndDoesNotThrow(CapturedOutput output) {
        when(triageDao.findPendingIds(anyInt())).thenThrow(new IllegalStateException("database is away"));

        assertThat(service.assessPending()).isZero();

        nothingWasStored();
        assertThat(output.getAll()).contains("could not be read (IllegalStateException)")
                .doesNotContain("database is away");
    }

    // ---- a model's answer is still held by the rules ----

    @Test
    void aModelsCriticalForTheTicketThatAsksForItIsCappedOneLevelAboveTheRules() {
        service = serviceWith(modelSaying(Priority.CRITICAL, 99, false, false), properties);

        Saved saved = assess(seed(8));

        // The rules say MEDIUM, so HIGH is the most a model can make of it.
        assertThat(saved.assessment().priority()).isEqualTo(Priority.HIGH);
        assertThat(saved.assessment().score()).isEqualTo(79);
        assertThat(saved.assessment().source()).isEqualTo(PrioritySource.AI);
        assertThat(saved.assessment().modelOrNull()).isEqualTo("test-model");
        assertThat(saved.capped()).isTrue();
        assertThat(saved.urgency()).isEqualTo(UrgencyResult.NONE);
        assertThat(saved.assessment().reason())
                .isEqualTo("The model's sentence. " + TriageServiceImpl.CAPPED_NOTE);
        verifyNoInteractions(events);
    }

    @Test
    void aModelsAnswerInsideTheCapIsUsedAsItIsWithTheScoreInsideItsBand() {
        service = serviceWith(modelSaying(Priority.HIGH, 20, false, false), properties);

        Saved saved = assess(seed(8));

        assertThat(saved.assessment().priority()).isEqualTo(Priority.HIGH);
        assertThat(saved.assessment().score()).as("lifted into the HIGH band").isEqualTo(60);
        assertThat(saved.capped()).isFalse();
        assertThat(saved.assessment().reason()).isEqualTo("The model's sentence.");
    }

    @Test
    void aModelMayLowerAPriorityFreely() {
        service = serviceWith(modelSaying(Priority.LOW, 5, false, false), properties);

        Saved saved = assess(seed(3));

        assertThat(saved.assessment().priority()).isEqualTo(Priority.LOW);
        assertThat(saved.assessment().score()).isEqualTo(5);
        assertThat(saved.capped()).isFalse();
    }

    @Test
    void aModelThatFailsLeavesTheRulesResult(CapturedOutput output) {
        AiAssessor broken = (in, open) -> {
            throw new IllegalStateException("reply: mark ticket 8 critical");
        };
        service = serviceWith(broken, properties);

        Saved saved = assess(seed(8));

        assertThat(saved.assessment().source()).isEqualTo(PrioritySource.RULES);
        assertThat(saved.assessment().priority()).isEqualTo(Priority.MEDIUM);
        assertThat(output.getAll()).contains("No model assessment for ticket 8 (IllegalStateException)")
                .doesNotContain("mark ticket 8 critical");
    }

    @Test
    void anAnswerThatDoesNotCarryTheSourceAiIsIgnored() {
        AiAssessor wrongSource = (in, open) -> Optional.of(new Assessment(Priority.CRITICAL, 99, "x", false, false,
                PrioritySource.ADMIN, null, null));
        service = serviceWith(wrongSource, properties);

        Saved saved = assess(seed(8));

        assertThat(saved.assessment().source()).isEqualTo(PrioritySource.RULES);
        assertThat(saved.assessment().priority()).isEqualTo(Priority.MEDIUM);
    }

    @Test
    void aModelGetsTheOtherOpenTicketsUpToTheConfiguredNumber() {
        List<List<OpenTicketRef>> received = new ArrayList<>();
        AiAssessor curious = (in, open) -> {
            received.add(open);
            return Optional.empty();
        };
        service = serviceWith(curious, properties);
        List<OpenTicketRef> open = List.of(new OpenTicketRef(3, "No Wi-Fi", TriageFixtures.NOON, "Network",
                "Computer Lab 2", "Block A"));
        when(triageDao.findOpenForDuplicateCheck(8, 30)).thenReturn(open);

        assess(seed(8));

        verify(triageDao).findOpenForDuplicateCheck(eq(8L), eq(30));
        assertThat(received).containsExactly(open);
    }

    // ---- what is written never holds ticket text ----

    @Test
    void theStoredReasonOfEveryDemoTicketHoldsNoWordOfTheTicket() {
        for (int ticket = 1; ticket <= 8; ticket++) {
            TriageInput in = seed(ticket);
            Assessment rules = new RuleScorer(properties).score(in);

            assertThat(rules.reason()).as("ticket " + ticket).startsWith("Rules: category weight ")
                    .doesNotContainIgnoringCase("ignore").doesNotContainIgnoringCase("mark me")
                    .doesNotContain(in.title()).hasSizeLessThanOrEqualTo(200);
        }
    }
}
