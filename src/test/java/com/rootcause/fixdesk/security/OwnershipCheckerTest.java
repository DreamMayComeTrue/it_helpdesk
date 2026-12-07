package com.rootcause.fixdesk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.Role;

import org.junit.jupiter.api.Test;

class OwnershipCheckerTest {

    private static final long REPORTER = 10;
    private static final Long ASSIGNEE = 20L;

    private final OwnershipChecker checker = new OwnershipChecker();

    @Test
    void reporterAssigneeAndAdminMayAccess() {
        assertThat(checker.canAccessTicket(new SessionUser(10, "Owner", Role.USER), REPORTER, ASSIGNEE)).isTrue();
        assertThat(checker.canAccessTicket(new SessionUser(20, "Tech", Role.TECHNICIAN), REPORTER, ASSIGNEE)).isTrue();
        assertThat(checker.canAccessTicket(new SessionUser(99, "Admin", Role.ADMIN), REPORTER, ASSIGNEE)).isTrue();
    }

    @Test
    void anotherUserOrAnotherTechnicianMayNot() {
        assertThat(checker.canAccessTicket(new SessionUser(11, "Other", Role.USER), REPORTER, ASSIGNEE)).isFalse();
        assertThat(checker.canAccessTicket(new SessionUser(21, "Tech 2", Role.TECHNICIAN), REPORTER, ASSIGNEE)).isFalse();
    }

    @Test
    void unassignedTicketIsOnlyForReporterAndAdmin() {
        assertThat(checker.canAccessTicket(new SessionUser(20, "Tech", Role.TECHNICIAN), REPORTER, null)).isFalse();
        assertThat(checker.canAccessTicket(new SessionUser(10, "Owner", Role.USER), REPORTER, null)).isTrue();
    }

    @Test
    void noSessionUserMeansNoAccess() {
        assertThat(checker.canAccessTicket(null, REPORTER, ASSIGNEE)).isFalse();
    }

    // ---- canViewTicket: the same three, plus a technician on an OPEN ticket nobody is assigned to ----

    private static final SessionUser OWNER = new SessionUser(10, "Owner", Role.USER);
    private static final SessionUser OTHER_USER = new SessionUser(11, "Other", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Tech", Role.TECHNICIAN);
    private static final SessionUser OTHER_TECH = new SessionUser(21, "Tech 2", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(99, "Admin", Role.ADMIN);

    @Test
    void reporterAssigneeAndAdminMayViewATicketInAnyStatus() {
        for (String status : new String[] {"OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED"}) {
            assertThat(checker.canViewTicket(OWNER, REPORTER, ASSIGNEE, status)).as("owner " + status).isTrue();
            assertThat(checker.canViewTicket(TECH, REPORTER, ASSIGNEE, status)).as("assignee " + status).isTrue();
            assertThat(checker.canViewTicket(ADMIN, REPORTER, ASSIGNEE, status)).as("admin " + status).isTrue();
            assertThat(checker.canViewTicket(ADMIN, REPORTER, null, status)).as("admin, unassigned " + status).isTrue();
        }
    }

    @Test
    void anyTechnicianMayViewAnOpenTicketThatNobodyIsAssignedTo() {
        assertThat(checker.canViewTicket(TECH, REPORTER, null, "OPEN")).isTrue();
        assertThat(checker.canViewTicket(OTHER_TECH, REPORTER, null, "OPEN")).isTrue();
    }

    @Test
    void aTechnicianMayNotViewAnOpenTicketAssignedToSomeoneElse() {
        assertThat(checker.canViewTicket(OTHER_TECH, REPORTER, ASSIGNEE, "OPEN")).isFalse();
    }

    @Test
    void aTechnicianMayNotViewAnUnassignedTicketThatIsNoLongerOpen() {
        // Cancelled by its reporter before anyone took it: it has left the shared queue.
        for (String status : new String[] {"IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED", "open", null}) {
            assertThat(checker.canViewTicket(TECH, REPORTER, null, status)).as("unassigned " + status).isFalse();
        }
    }

    @Test
    void aTechnicianMayNotViewATicketInProgressWithSomeoneElse() {
        assertThat(checker.canViewTicket(OTHER_TECH, REPORTER, ASSIGNEE, "IN_PROGRESS")).isFalse();
        assertThat(checker.canViewTicket(OTHER_TECH, REPORTER, ASSIGNEE, "RESOLVED")).isFalse();
    }

    @Test
    void anotherUserNeverViewsTheTicketNotEvenWhileItIsOpenAndUnassigned() {
        assertThat(checker.canViewTicket(OTHER_USER, REPORTER, null, "OPEN")).isFalse();
        assertThat(checker.canViewTicket(OTHER_USER, REPORTER, ASSIGNEE, "IN_PROGRESS")).isFalse();
        assertThat(checker.canViewTicket(null, REPORTER, null, "OPEN")).isFalse();
    }

    @Test
    void theOlderAccessRuleIsUnchangedAnUnassignedTicketIsNotTheTechniciansYet() {
        assertThat(checker.canAccessTicket(TECH, REPORTER, null)).isFalse();
    }

    @Test
    void requireThrowsForbiddenForOthers() {
        assertThatThrownBy(() ->
                checker.requireTicketAccess(new SessionUser(11, "Other", Role.USER), REPORTER, ASSIGNEE))
                .isInstanceOf(ForbiddenException.class);
        assertThatCode(() ->
                checker.requireTicketAccess(new SessionUser(10, "Owner", Role.USER), REPORTER, ASSIGNEE))
                .doesNotThrowAnyException();
    }
}
