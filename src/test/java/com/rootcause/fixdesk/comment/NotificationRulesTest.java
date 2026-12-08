package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Who is told about what, and in which words: the table of the plan, with no database. */
class NotificationRulesTest {

    private static final long REPORTER = 10;
    private static final long TECHNICIAN = 20;
    private static final long ADMIN = 1;
    private static final long TICKET = 7;

    // ---- assigned ----

    @Test
    void anAssignmentTellsTheTechnicianFirstAndThenTheReporter() {
        assertThat(NotificationRules.assigned(TECHNICIAN, REPORTER, ADMIN)).containsExactly(TECHNICIAN, REPORTER);
    }

    @Test
    void whoeverAssignedIsNotToldAboutTheirOwnAssignment() {
        // A technician taking a ticket for themselves would be the actor and the technician at once.
        assertThat(NotificationRules.assigned(TECHNICIAN, REPORTER, TECHNICIAN)).containsExactly(REPORTER);
    }

    // ---- status changes ----

    @Test
    void aStartTellsTheReporterAndTheAssignee() {
        assertThat(NotificationRules.statusChanged("OPEN", "IN_PROGRESS", REPORTER, TECHNICIAN, ADMIN))
                .containsExactly(REPORTER, TECHNICIAN);
    }

    @Test
    void aTechnicianWhoStartsTheirOwnTicketIsNotToldAboutIt() {
        assertThat(NotificationRules.statusChanged("OPEN", "IN_PROGRESS", REPORTER, TECHNICIAN, TECHNICIAN))
                .containsExactly(REPORTER);
    }

    @Test
    void aResolveTellsTheReporterOnly() {
        assertThat(NotificationRules.statusChanged("IN_PROGRESS", "RESOLVED", REPORTER, TECHNICIAN, TECHNICIAN))
                .containsExactly(REPORTER);
        // Resolved by an admin for the technician: still the reporter only.
        assertThat(NotificationRules.statusChanged("IN_PROGRESS", "RESOLVED", REPORTER, TECHNICIAN, ADMIN))
                .containsExactly(REPORTER);
    }

    @Test
    void aCloseByAnAdminTellsTheReporterAndTheAssignee() {
        assertThat(NotificationRules.statusChanged("RESOLVED", "CLOSED", REPORTER, TECHNICIAN, ADMIN))
                .containsExactly(REPORTER, TECHNICIAN);
    }

    @Test
    void aConfirmedFixTellsTheAssigneeOnly() {
        assertThat(NotificationRules.statusChanged("RESOLVED", "CLOSED", REPORTER, TECHNICIAN, REPORTER))
                .containsExactly(TECHNICIAN);
    }

    @Test
    void aReopenTellsTheAssigneeOnly() {
        assertThat(NotificationRules.statusChanged("RESOLVED", "IN_PROGRESS", REPORTER, TECHNICIAN, REPORTER))
                .containsExactly(TECHNICIAN);
    }

    @Test
    void aTicketWithoutAnAssigneeNotifiesNobodyInThatPlace() {
        assertThat(NotificationRules.statusChanged("OPEN", "IN_PROGRESS", REPORTER, null, ADMIN))
                .containsExactly(REPORTER);
        assertThat(NotificationRules.statusChanged("RESOLVED", "IN_PROGRESS", REPORTER, null, REPORTER)).isEmpty();
        assertThat(NotificationRules.cancelled(null, REPORTER)).isEmpty();
        assertThat(NotificationRules.commented(REPORTER, null, REPORTER)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"OPEN, RESOLVED", "OPEN, CLOSED", "OPEN, CANCELLED", "IN_PROGRESS, CANCELLED", "IN_PROGRESS, OPEN",
            "CLOSED, OPEN", "CANCELLED, OPEN", "RESOLVED, OPEN", "IN_PROGRESS, CLOSED", "bogus, IN_PROGRESS"})
    void aChangeThatIsNotInTheTableNotifiesNobodyAndHasNoSentence(String from, String to) {
        assertThat(NotificationRules.statusChanged(from, to, REPORTER, TECHNICIAN, ADMIN)).isEmpty();
        assertThat(NotificationMessages.statusChanged(from, to, TICKET, false)).isNull();
    }

    @Test
    void aMissingStatusNotifiesNobody() {
        assertThat(NotificationRules.statusChanged(null, null, REPORTER, TECHNICIAN, ADMIN)).isEmpty();
        assertThat(NotificationMessages.statusChanged(null, "IN_PROGRESS", TICKET, false)).isNull();
    }

    // ---- cancel and comment ----

    @Test
    void aCancelTellsTheAssigneeIfThereIsOne() {
        assertThat(NotificationRules.cancelled(TECHNICIAN, REPORTER)).containsExactly(TECHNICIAN);
    }

    @Test
    void aCommentTellsTheReporterAndTheAssigneeButNeverItsAuthor() {
        assertThat(NotificationRules.commented(REPORTER, TECHNICIAN, ADMIN)).containsExactly(REPORTER, TECHNICIAN);
        assertThat(NotificationRules.commented(REPORTER, TECHNICIAN, REPORTER)).containsExactly(TECHNICIAN);
        assertThat(NotificationRules.commented(REPORTER, TECHNICIAN, TECHNICIAN)).containsExactly(REPORTER);
    }

    // ---- nobody twice, the actor never ----

    @Test
    void nobodyIsEverInTheSetTwice() {
        // The reporter is also the assignee here: only possible with unusual data, and still one notification.
        assertThat(NotificationRules.statusChanged("OPEN", "IN_PROGRESS", REPORTER, REPORTER, ADMIN))
                .containsExactly(REPORTER);
        assertThat(NotificationRules.assigned(TECHNICIAN, TECHNICIAN, ADMIN)).containsExactly(TECHNICIAN);
        assertThat(NotificationRules.commented(REPORTER, REPORTER, ADMIN)).containsExactly(REPORTER);
    }

    @Test
    void theActorIsNeverInAnySet() {
        for (long actor : List.of(REPORTER, TECHNICIAN, ADMIN)) {
            Set<Long> everyone = new LinkedHashSet<>();
            everyone.addAll(NotificationRules.assigned(TECHNICIAN, REPORTER, actor));
            everyone.addAll(NotificationRules.statusChanged("OPEN", "IN_PROGRESS", REPORTER, TECHNICIAN, actor));
            everyone.addAll(NotificationRules.statusChanged("IN_PROGRESS", "RESOLVED", REPORTER, TECHNICIAN, actor));
            everyone.addAll(NotificationRules.statusChanged("RESOLVED", "CLOSED", REPORTER, TECHNICIAN, actor));
            everyone.addAll(NotificationRules.statusChanged("RESOLVED", "IN_PROGRESS", REPORTER, TECHNICIAN, actor));
            everyone.addAll(NotificationRules.cancelled(TECHNICIAN, actor));
            everyone.addAll(NotificationRules.commented(REPORTER, TECHNICIAN, actor));

            assertThat(everyone).as("actor " + actor).doesNotContain(actor);
        }
    }

    @Test
    void theSetsKeepTheirOrder() {
        assertThat(NotificationRules.commented(REPORTER, TECHNICIAN, ADMIN)).isInstanceOf(LinkedHashSet.class);
        assertThat(NotificationRules.statusChanged("OPEN", "CLOSED", REPORTER, TECHNICIAN, ADMIN))
                .isInstanceOf(LinkedHashSet.class);
    }

    // ---- the sentences ----

    @Test
    void theSentencesAreTheOnesOfThePlan() {
        assertThat(NotificationMessages.assignedToYou(TICKET)).isEqualTo("Ticket #7 was assigned to you.");
        assertThat(NotificationMessages.assignedToTechnician(TICKET))
                .isEqualTo("Ticket #7 was assigned to a technician.");
        assertThat(NotificationMessages.statusChanged("OPEN", "IN_PROGRESS", TICKET, false))
                .isEqualTo("Work has started on ticket #7.");
        assertThat(NotificationMessages.statusChanged("IN_PROGRESS", "RESOLVED", TICKET, false))
                .isEqualTo("Ticket #7 was resolved. Please confirm the fix or reopen it.");
        assertThat(NotificationMessages.statusChanged("RESOLVED", "CLOSED", TICKET, true))
                .isEqualTo("The reporter confirmed the fix for ticket #7.");
        assertThat(NotificationMessages.statusChanged("RESOLVED", "CLOSED", TICKET, false))
                .isEqualTo("Ticket #7 was closed.");
        assertThat(NotificationMessages.statusChanged("RESOLVED", "IN_PROGRESS", TICKET, true))
                .isEqualTo("Ticket #7 was reopened by the reporter.");
        assertThat(NotificationMessages.cancelled(TICKET)).isEqualTo("Ticket #7 was cancelled by the reporter.");
        assertThat(NotificationMessages.commented("Siti Aminah Omar", TICKET))
                .isEqualTo("Siti Aminah Omar commented on ticket #7.");
    }

    @Test
    void theUrgentSentenceNamesTheLevelAndWhetherItIsVerified() {
        assertThat(NotificationMessages.urgent(TICKET, "LIFE_SAFETY", true))
                .isEqualTo("Urgent: ticket #7 needs attention now (life safety).");
        assertThat(NotificationMessages.urgent(TICKET, "LIFE_SAFETY", false))
                .isEqualTo("Urgent: ticket #7 needs attention now (life safety, not yet verified).");
        assertThat(NotificationMessages.urgent(TICKET, "ACCESS_CRITICAL", true))
                .isEqualTo("Urgent: ticket #7 needs attention now (access critical).");
        // "Verified" is a life-safety question only.
        assertThat(NotificationMessages.urgent(TICKET, "ACCESS_CRITICAL", false))
                .isEqualTo("Urgent: ticket #7 needs attention now (access critical).");
    }

    @Test
    void noSentenceTakesTicketTextSoNoneCanHoldIt() {
        // Every method takes numbers, status codes and flags; the author's name is the only free text.
        for (Method method : NotificationMessages.class.getDeclaredMethods()) {
            if (Modifier.isPrivate(method.getModifiers()) || method.isSynthetic()) {
                continue;
            }
            long strings = Arrays.stream(method.getParameterTypes()).filter(String.class::equals).count();
            switch (method.getName()) {
                case "statusChanged" -> assertThat(strings).as("from and to").isEqualTo(2);
                case "commented", "urgent" -> assertThat(strings).as(method.getName()).isEqualTo(1);
                default -> assertThat(strings).as(method.getName()).isZero();
            }
        }
    }

    @Test
    void everySentenceFitsTheMessageColumnEvenWithTheLongestNameAndId() {
        String longestName = "N".repeat(100);

        assertThat(NotificationMessages.commented(longestName, Long.MAX_VALUE)).hasSizeLessThanOrEqualTo(255);
        assertThat(NotificationMessages.commented("N".repeat(5000), Long.MAX_VALUE)).hasSizeLessThanOrEqualTo(255);
        assertThat(NotificationMessages.urgent(Long.MAX_VALUE, "LIFE_SAFETY", false)).hasSizeLessThanOrEqualTo(255);
        assertThat(NotificationMessages.statusChanged("IN_PROGRESS", "RESOLVED", Long.MAX_VALUE, false))
                .hasSizeLessThanOrEqualTo(255);
    }

    @Test
    void aCommentByAnAuthorWithoutANameStillReadsAsASentence() {
        assertThat(NotificationMessages.commented(null, TICKET)).isEqualTo("Someone commented on ticket #7.");
        assertThat(NotificationMessages.commented("   ", TICKET)).isEqualTo("Someone commented on ticket #7.");
    }
}
