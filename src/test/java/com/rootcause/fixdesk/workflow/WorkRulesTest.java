package com.rootcause.fixdesk.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Ticket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WorkRulesTest {

    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser REPORTER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final WorkRules rules = new WorkRules();

    /** Ticket 7, reported by user 10. */
    private static Ticket ticket(String status, Long assigneeId) {
        return new Ticket(7, "Projector will not turn on", "No light at all.", 2, 4, null, REPORTER.id(),
                assigneeId, status, "PENDING", null, null, "NONE", false, true, null, null, null, CREATED,
                CREATED, null, "Projector / AV", "Lecture Room 1", "Block A", "Aina",
                assigneeId == null ? null : "Farid");
    }

    private static Long id(String text) {
        return text == null || text.isBlank() ? null : Long.valueOf(text.trim());
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            // status,      assignee, technician 20, technician 21, admin
            "OPEN,          -,        true,  true,  true",
            "OPEN,          20,       true,  false, true",
            "IN_PROGRESS,   20,       true,  false, true",
            "RESOLVED,      20,       true,  false, true",
            "CLOSED,        20,       true,  false, true",
            "CANCELLED,     20,       true,  false, true",
            // Nobody is assigned and the ticket has left the queue: only an admin.
            "IN_PROGRESS,   -,        false, false, true",
            "RESOLVED,      -,        false, false, true",
            "CLOSED,        -,        false, false, true",
            "CANCELLED,     -,        false, false, true",
    })
    void canWorkFollowsTheTable(String status, String assignee, boolean tech, boolean otherTech, boolean admin) {
        Ticket ticket = ticket(status, id(assignee));

        assertThat(rules.canWork(TECH, ticket)).as("technician 20").isEqualTo(tech);
        assertThat(rules.canWork(OTHER_TECH, ticket)).as("technician 21").isEqualTo(otherTech);
        assertThat(rules.canWork(ADMIN, ticket)).as("admin").isEqualTo(admin);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"OPEN, -", "OPEN, 20", "IN_PROGRESS, 20", "RESOLVED, 20", "CLOSED, 20"})
    void aUserNeverWorksOnATicketNotEvenTheirOwn(String status, String assignee) {
        assertThat(rules.canWork(REPORTER, ticket(status, id(assignee)))).isFalse();
    }

    @Test
    void aUserWhoseIdEqualsTheAssigneeIdStillDoesNotWorkOnIt() {
        // The role decides, not the id alone.
        SessionUser user = new SessionUser(20, "Same id", Role.USER);

        assertThat(rules.canWork(user, ticket("IN_PROGRESS", 20L))).isFalse();
    }

    @Test
    void nobodyLoggedInAndNoTicketMeanNo() {
        assertThat(rules.canWork(null, ticket("OPEN", null))).isFalse();
        assertThat(rules.canWork(ADMIN, null)).isFalse();
        assertThat(rules.canWork(null, null, "OPEN")).isFalse();
    }

    @Test
    void theRuleForARowWithOnlyAssigneeAndStatusIsTheSame() {
        assertThat(rules.canWork(TECH, null, "OPEN")).isTrue();
        assertThat(rules.canWork(TECH, 20L, "IN_PROGRESS")).isTrue();
        assertThat(rules.canWork(TECH, 21L, "OPEN")).isFalse();
        assertThat(rules.canWork(TECH, null, "IN_PROGRESS")).isFalse();
        assertThat(rules.canWork(TECH, null, null)).isFalse();
        assertThat(rules.canWork(ADMIN, 21L, "CLOSED")).isTrue();
        assertThat(rules.canWork(REPORTER, null, "OPEN")).isFalse();
    }

    @Test
    void theRulesHoldNoState() {
        assertThat(WorkRules.class.getDeclaredFields()).isEmpty();
    }
}
