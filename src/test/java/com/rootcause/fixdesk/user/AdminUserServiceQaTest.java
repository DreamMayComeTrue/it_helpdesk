package com.rootcause.fixdesk.user;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;

/** QA edge cases for AdminUserServiceImpl: when the admin lock is (not) taken, and email normalisation. */
class AdminUserServiceQaTest {

    private static final String IP = "10.0.0.1";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final UserDao userDao = mock(UserDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final AdminUserServiceImpl service =
            new AdminUserServiceImpl(userDao, mock(PasswordService.class), audit);

    private void stored(long id, String email, Role role, boolean active) {
        when(userDao.findById(id)).thenReturn(Optional.of(
                new User(id, "Person " + id, email, "hash", role, active, "ON_DUTY", CREATED)));
    }

    private static AdminUserEditForm edit(String name, String email, Role role) {
        AdminUserEditForm form = new AdminUserEditForm();
        form.setName(name);
        form.setEmail(email);
        form.setRole(role);
        return form;
    }

    @Test
    void renamingAnotherAdminWithoutChangingTheRoleNeedsNoAdminCount() {
        stored(2, "second@utm.my", Role.ADMIN, true);

        service.update(ADMIN, 2, edit("New Name", "second@utm.my", Role.ADMIN), IP);

        verify(userDao, never()).lockActiveAdminIds();
        verify(userDao).updateNameEmailRole(2, "New Name", "second@utm.my", Role.ADMIN);
    }

    @Test
    void anEmailThatDiffersOnlyInCaseAndSpacesIsNotAChange() {
        stored(20, "farid@utm.my", Role.TECHNICIAN, true);

        service.update(ADMIN, 20, edit("Person 20", "  FARID@UTM.MY ", Role.TECHNICIAN), IP);

        verify(userDao).existsByEmailForOtherUser("farid@utm.my", 20);
        verify(userDao, never()).updateNameEmailRole(anyLong(), any(), any(), any());
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void deactivatingATechnicianWhileOnlyOneAdminRemainsIsAllowed() {
        stored(20, "farid@utm.my", Role.TECHNICIAN, true);
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L));

        service.deactivate(ADMIN, 20, IP);

        verify(userDao).deactivate(20);
        // Every deactivation takes the lock before it reads the target; one admin left does not stop this one.
        verify(userDao).lockActiveAdminIds();
    }

    @Test
    void demotingAnAdminToUserWithAnotherAdminLeftClearsStaffFields() {
        stored(2, "second@utm.my", Role.ADMIN, true);
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        service.update(ADMIN, 2, edit("Person 2", "second@utm.my", Role.USER), IP);

        verify(userDao).updateNameEmailRole(2, "Person 2", "second@utm.my", Role.USER);
        verify(userDao).clearStaffFields(2);
    }

    @Test
    void anAdminCannotChangeTheirOwnRoleEvenWhenOtherAdminsExist() {
        stored(1, "admin@utm.my", Role.ADMIN, true);
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L, 3L));

        assertThatThrownBy(() -> service.update(ADMIN, 1, edit("Person 1", "admin@utm.my", Role.TECHNICIAN), IP))
                .isInstanceOf(AdminRuleException.class)
                .hasMessage("You cannot change your own role. Ask another admin.");
        verify(userDao, never()).updateNameEmailRole(anyLong(), any(), any(), any());
    }

    @Test
    void anAdminCannotDeactivateTheirOwnAccountEvenWhenItIsAlreadyInactiveInTheDatabase() {
        stored(1, "admin@utm.my", Role.ADMIN, false);

        assertThatThrownBy(() -> service.deactivate(ADMIN, 1, IP))
                .isInstanceOf(AdminRuleException.class);
        verify(userDao, never()).deactivate(anyLong());
    }
}
