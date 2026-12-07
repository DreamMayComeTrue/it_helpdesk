package com.rootcause.fixdesk.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every combination of (target role, target active, new role, actor is the target, number of
 * active admins) for edit and deactivate, against the rules of plan section 3.3 and AC-25/AC-26.
 * The order of the checks changed (the lock now comes first); the outcomes must not.
 */
class AdminUserRulesMatrixQaTest {

    private static final String IP = "10.0.0.9";
    private static final long ACTOR_ID = 1;
    private static final long OTHER_ID = 30;
    private static final SessionUser ACTOR = new SessionUser(ACTOR_ID, "Admin", Role.ADMIN);
    private static final String LAST_ADMIN = "FixDesk must keep at least one active admin.";
    private static final String OWN_ROLE = "You cannot change your own role. Ask another admin.";
    private static final String OWN_ACCOUNT = "You cannot deactivate your own account.";

    private final UserDao userDao = mock(UserDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final AdminUserServiceImpl service =
            new AdminUserServiceImpl(userDao, mock(PasswordService.class), audit);

    private static List<Long> activeAdmins(int count) {
        List<Long> ids = new ArrayList<>();
        for (long i = 0; i < count; i++) {
            ids.add(100 + i);
        }
        return ids;
    }

    private long storedTarget(Role role, boolean active, boolean actorIsTarget) {
        long id = actorIsTarget ? ACTOR_ID : OTHER_ID;
        when(userDao.findById(id)).thenReturn(Optional.of(new User(id, "Target", "target@utm.my", "h", role, active,
                "ON_DUTY", LocalDateTime.of(2026, 12, 1, 9, 0))));
        return id;
    }

    private void nothingWritten() {
        verify(userDao, never()).updateNameEmailRole(anyLong(), any(), any(), any());
        verify(userDao, never()).clearStaffFields(anyLong());
        verify(userDao, never()).deactivate(anyLong());
    }

    private void refusedWith(Runnable call, long targetId, String message) {
        assertThatThrownBy(call::run).isInstanceOf(AdminRuleException.class).hasMessage(message);
        nothingWritten();
        verify(audit, times(1)).log(eq(ACTOR_ID), eq("ADMIN_PROTECTION_REFUSED"), eq("USER"), eq(targetId),
                anyString(), eq(IP));
        verify(audit, times(1)).log(any(), anyString(), any(), any(), any(), any());
    }

    static Stream<Arguments> updateCombinations() {
        List<Arguments> all = new ArrayList<>();
        for (Role targetRole : List.of(Role.ADMIN, Role.TECHNICIAN)) {
            for (boolean active : List.of(true, false)) {
                for (Role newRole : Role.values()) {
                    for (boolean actorIsTarget : List.of(true, false)) {
                        for (int admins : List.of(1, 2)) {
                            all.add(Arguments.of(targetRole, active, newRole, actorIsTarget, admins));
                        }
                    }
                }
            }
        }
        return all.stream();
    }

    @ParameterizedTest(name = "update target={0} active={1} newRole={2} self={3} activeAdmins={4}")
    @MethodSource("updateCombinations")
    void updateGivesThePlannedOutcome(Role targetRole, boolean active, Role newRole, boolean actorIsTarget,
                                      int admins) {
        long id = storedTarget(targetRole, active, actorIsTarget);
        when(userDao.lockActiveAdminIds()).thenReturn(activeAdmins(admins));
        AdminUserEditForm form = new AdminUserEditForm();
        form.setName("Renamed Target");
        form.setEmail("target@utm.my");
        form.setRole(newRole);
        boolean roleChanges = newRole != targetRole;

        Runnable call = () -> service.update(ACTOR, id, form, IP);
        if (actorIsTarget && roleChanges) {
            refusedWith(call, id, OWN_ROLE);
        } else if (active && targetRole == Role.ADMIN && newRole != Role.ADMIN && admins <= 1) {
            refusedWith(call, id, LAST_ADMIN);
        } else {
            assertThat(service.update(ACTOR, id, form, IP)).isTrue();
            verify(userDao).updateNameEmailRole(id, "Renamed Target", "target@utm.my", newRole);
            verify(audit).log(eq(ACTOR_ID), eq("USER_UPDATED"), eq("USER"), eq(id), anyString(), eq(IP));
            verify(audit, times(roleChanges ? 1 : 0)).log(eq(ACTOR_ID), eq("USER_ROLE_CHANGED"), eq("USER"),
                    eq(id), eq(targetRole.name() + " -> " + newRole.name()), eq(IP));
            verify(audit, never()).log(any(), eq("ADMIN_PROTECTION_REFUSED"), any(), any(), any(), any());
            verify(userDao, times(newRole == Role.USER ? 1 : 0)).clearStaffFields(id);
        }
    }

    static Stream<Arguments> deactivateCombinations() {
        List<Arguments> all = new ArrayList<>();
        for (Role targetRole : Role.values()) {
            for (boolean active : List.of(true, false)) {
                for (boolean actorIsTarget : List.of(true, false)) {
                    for (int admins : List.of(1, 2)) {
                        all.add(Arguments.of(targetRole, active, actorIsTarget, admins));
                    }
                }
            }
        }
        return all.stream();
    }

    @ParameterizedTest(name = "deactivate target={0} active={1} self={2} activeAdmins={3}")
    @MethodSource("deactivateCombinations")
    void deactivateGivesThePlannedOutcome(Role targetRole, boolean active, boolean actorIsTarget, int admins) {
        long id = storedTarget(targetRole, active, actorIsTarget);
        when(userDao.lockActiveAdminIds()).thenReturn(activeAdmins(admins));

        Runnable call = () -> service.deactivate(ACTOR, id, IP);
        if (actorIsTarget) {
            refusedWith(call, id, OWN_ACCOUNT);
        } else if (!active) {
            service.deactivate(ACTOR, id, IP);
            nothingWritten();
            verifyNoInteractions(audit);
        } else if (targetRole == Role.ADMIN && admins <= 1) {
            refusedWith(call, id, LAST_ADMIN);
        } else {
            service.deactivate(ACTOR, id, IP);
            verify(userDao).deactivate(id);
            verify(audit).log(ACTOR_ID, "USER_DEACTIVATED", "USER", id, null, IP);
            verify(audit, times(1)).log(any(), anyString(), any(), any(), any(), any());
        }
    }
}
