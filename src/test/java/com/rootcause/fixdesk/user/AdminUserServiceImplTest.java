package com.rootcause.fixdesk.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.invocation.Invocation;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

class AdminUserServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final String PASSWORD = "first-secret-pw";
    private static final String HASH = "hash-of-the-first-one";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final String LAST_ADMIN = "FixDesk must keep at least one active admin.";

    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);

    private final UserDao userDao = mock(UserDao.class);
    private final PasswordService passwords = mock(PasswordService.class);
    private final AuditService audit = mock(AuditService.class);
    private final AdminUserServiceImpl service = new AdminUserServiceImpl(userDao, passwords, audit);

    private static User user(long id, String name, String email, Role role, boolean active) {
        return new User(id, name, email, "stored-hash", role, active, role.isStaff() ? "ON_DUTY" : "OFF_DUTY",
                CREATED);
    }

    private void stored(User user) {
        when(userDao.findById(user.id())).thenReturn(Optional.of(user));
    }

    private static AdminUserCreateForm createForm(String name, String email, Role role) {
        AdminUserCreateForm form = new AdminUserCreateForm();
        form.setName(name);
        form.setEmail(email);
        form.setRole(role);
        form.setPassword(PASSWORD);
        form.setConfirmPassword(PASSWORD);
        return form;
    }

    private static AdminUserEditForm editForm(String name, String email, Role role) {
        AdminUserEditForm form = new AdminUserEditForm();
        form.setName(name);
        form.setEmail(email);
        form.setRole(role);
        return form;
    }

    private void nothingWasWrittenToUsers() {
        verify(userDao, never()).insert(any(), any(), any(), any());
        verify(userDao, never()).updateNameEmailRole(anyLong(), any(), any(), any());
        verify(userDao, never()).clearStaffFields(anyLong());
        verify(userDao, never()).deactivate(anyLong());
        verify(userDao, never()).reactivate(anyLong());
    }

    /** Whatever a test did, no argument of any audit call carries a password or a hash. */
    @AfterEach
    void noAuditArgumentCarriesASecret() {
        for (Invocation call : mockingDetails(audit).getInvocations()) {
            for (Object argument : call.getArguments()) {
                if (argument instanceof String text) {
                    assertThat(text).as(call.toString()).doesNotContain(PASSWORD).doesNotContain(HASH)
                            .doesNotContain("stored-hash");
                }
            }
        }
    }

    // ---- list and editForm ----

    @Test
    void listMapsEveryAccountToARowWithoutAHash() {
        when(userDao.findAll()).thenReturn(List.of(
                user(1, "Admin", "admin@utm.my", Role.ADMIN, true),
                user(10, "Aina", "aina@utm.my", Role.USER, false)));

        assertThat(service.list()).containsExactly(
                new UserSummary(1, "Admin", "admin@utm.my", Role.ADMIN, true, "ON_DUTY", CREATED),
                new UserSummary(10, "Aina", "aina@utm.my", Role.USER, false, "OFF_DUTY", CREATED));
        assertThat(UserSummary.class.getRecordComponents()).extracting(c -> c.getName())
                .doesNotContain("passwordHash", "voicePinHash");
    }

    @Test
    void editFormCarriesNameEmailAndRole() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        AdminUserEditForm form = service.editForm(20);

        assertThat(form.getName()).isEqualTo("Farid");
        assertThat(form.getEmail()).isEqualTo("farid@utm.my");
        assertThat(form.getRole()).isEqualTo(Role.TECHNICIAN);
    }

    @Test
    void aMissingAccountIsNotFoundEverywhere() {
        when(userDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.editForm(99)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(ADMIN, 99, editForm("Name", "name@utm.my", Role.USER), IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.deactivate(ADMIN, 99, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.reactivate(ADMIN, 99, IP)).isInstanceOf(NotFoundException.class);
        nothingWasWrittenToUsers();
    }

    // ---- create ----

    @Test
    void createStoresATechnicianWithAHashedPasswordAndIsAudited() {
        when(passwords.validate(PASSWORD)).thenReturn(Optional.empty());
        when(passwords.hash(PASSWORD)).thenReturn(HASH);
        when(userDao.insert("Mei Ling", "meiling@utm.my", HASH, Role.TECHNICIAN)).thenReturn(30L);

        long id = service.create(ADMIN, createForm("  Mei Ling ", " MeiLing@UTM.my ", Role.TECHNICIAN), IP);

        assertThat(id).isEqualTo(30L);
        verify(userDao).insert("Mei Ling", "meiling@utm.my", HASH, Role.TECHNICIAN);
        verify(audit).log(1L, "USER_CREATED", "USER", 30L, "meiling@utm.my role=TECHNICIAN", IP);
    }

    @Test
    void createWithAnEmailThatExistsInAnyCaseOrWithSpacesIsRefused() {
        when(passwords.validate(PASSWORD)).thenReturn(Optional.empty());
        when(userDao.existsByEmail("aina@utm.my")).thenReturn(true);

        assertThatThrownBy(() -> service.create(ADMIN, createForm("Aina", "  Aina@UTM.my ", Role.USER), IP))
                .isInstanceOf(EmailAlreadyUsedException.class);

        verify(userDao).existsByEmail("aina@utm.my");
        nothingWasWrittenToUsers();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void createThatLosesARaceForTheEmailIsRefusedTheSameWay() {
        when(passwords.validate(PASSWORD)).thenReturn(Optional.empty());
        when(passwords.hash(PASSWORD)).thenReturn(HASH);
        when(userDao.insert(any(), any(), any(), any())).thenThrow(new DuplicateKeyException("uk email"));

        assertThatThrownBy(() -> service.create(ADMIN, createForm("Aina", "aina@utm.my", Role.USER), IP))
                .isInstanceOf(EmailAlreadyUsedException.class);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void createChecksThePasswordRuleAgain() {
        when(passwords.validate(PASSWORD)).thenReturn(Optional.of("Password must be at least 8 characters."));

        assertThatThrownBy(() -> service.create(ADMIN, createForm("Aina", "aina@utm.my", Role.USER), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWrittenToUsers();
    }

    @Test
    void createRefusesMissingValues() {
        when(passwords.validate(PASSWORD)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(ADMIN, createForm(" ", "aina@utm.my", Role.USER), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, createForm("Aina", " ", Role.USER), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, createForm("Aina", "aina@utm.my", null), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, createForm("x".repeat(101), "aina@utm.my", Role.USER), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWrittenToUsers();
    }

    // ---- update ----

    @Test
    void updateChangesNameAndEmailAndIsAuditedWithFieldNamesOnly() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.update(ADMIN, 20, editForm(" Farid Hassan ", "Farid.Hassan@UTM.my", Role.TECHNICIAN), IP);

        verify(userDao).existsByEmailForOtherUser("farid.hassan@utm.my", 20L);
        verify(userDao).updateNameEmailRole(20L, "Farid Hassan", "farid.hassan@utm.my", Role.TECHNICIAN);
        verify(userDao, never()).clearStaffFields(anyLong());
        // The new role is not ADMIN, so the admin rows are locked before the target is read.
        verify(userDao).lockActiveAdminIds();
        verify(audit).log(1L, "USER_UPDATED", "USER", 20L, "changed: name, email", IP);
        verify(audit, never()).log(any(), eq("USER_ROLE_CHANGED"), any(), any(), any(), any());
    }

    @Test
    void aRoleChangeIsAuditedOnItsOwnLineToo() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.update(ADMIN, 20, editForm("Farid", "farid@utm.my", Role.ADMIN), IP);

        verify(userDao).updateNameEmailRole(20L, "Farid", "farid@utm.my", Role.ADMIN);
        verify(userDao, never()).clearStaffFields(anyLong());
        verify(audit).log(1L, "USER_UPDATED", "USER", 20L, "changed: role", IP);
        verify(audit).log(1L, "USER_ROLE_CHANGED", "USER", 20L, "TECHNICIAN -> ADMIN", IP);
    }

    @Test
    void demotingStaffToUserClearsThePinAndTheDutyStatus() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.update(ADMIN, 20, editForm("Farid", "farid@utm.my", Role.USER), IP);

        InOrder order = inOrder(userDao);
        order.verify(userDao).updateNameEmailRole(20L, "Farid", "farid@utm.my", Role.USER);
        order.verify(userDao).clearStaffFields(20L);
        verify(audit).log(1L, "USER_ROLE_CHANGED", "USER", 20L, "TECHNICIAN -> USER", IP);
    }

    @Test
    void promotingAUserDoesNotClearStaffFields() {
        stored(user(10, "Aina", "aina@utm.my", Role.USER, true));

        service.update(ADMIN, 10, editForm("Aina", "aina@utm.my", Role.TECHNICIAN), IP);

        verify(userDao).updateNameEmailRole(10L, "Aina", "aina@utm.my", Role.TECHNICIAN);
        verify(userDao, never()).clearStaffFields(anyLong());
    }

    @Test
    void savingWithoutAChangeWritesAndAuditsNothing() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        boolean changed = service.update(ADMIN, 20, editForm("Farid", "farid@utm.my", Role.TECHNICIAN), IP);

        assertThat(changed).as("nothing changed, and the caller is told so").isFalse();
        nothingWasWrittenToUsers();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void updateTellsTheCallerWhenSomethingWasChanged() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        assertThat(service.update(ADMIN, 20, editForm("Farid Hassan", "farid@utm.my", Role.TECHNICIAN), IP)).isTrue();

        verify(userDao).updateNameEmailRole(20L, "Farid Hassan", "farid@utm.my", Role.TECHNICIAN);
    }

    @Test
    void updateToAnEmailOfAnotherAccountIsRefused() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));
        when(userDao.existsByEmailForOtherUser("aina@utm.my", 20)).thenReturn(true);

        assertThatThrownBy(() -> service.update(ADMIN, 20, editForm("Farid", " AINA@utm.my", Role.TECHNICIAN), IP))
                .isInstanceOf(EmailAlreadyUsedException.class);
        nothingWasWrittenToUsers();
    }

    @Test
    void updateThatLosesARaceForTheEmailIsRefusedTheSameWay() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));
        when(userDao.updateNameEmailRole(anyLong(), any(), any(), any())).thenThrow(new DuplicateKeyException("uk"));

        assertThatThrownBy(() -> service.update(ADMIN, 20, editForm("Farid", "aina@utm.my", Role.TECHNICIAN), IP))
                .isInstanceOf(EmailAlreadyUsedException.class);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void onlyNameEmailAndRoleEverReachTheDao() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.update(ADMIN, 20, editForm("Farid Hassan", "farid@utm.my", Role.TECHNICIAN), IP);

        // The edit form has no active flag, password or hash, and the service calls nothing that could set one.
        verify(userDao).lockActiveAdminIds();
        verify(userDao).findById(20L);
        verify(userDao).existsByEmailForOtherUser("farid@utm.my", 20L);
        verify(userDao).updateNameEmailRole(20L, "Farid Hassan", "farid@utm.my", Role.TECHNICIAN);
        verifyNoMoreInteractions(userDao);
    }

    // ---- the protection rules ----

    @Test
    void demotingTheOnlyActiveAdminIsRefusedWritesNothingAndIsAudited() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L));

        assertThatThrownBy(() -> service.update(otherAdmin, 1, editForm("Admin", "admin@utm.my", Role.TECHNICIAN), IP))
                .isInstanceOf(AdminRuleException.class).hasMessage(LAST_ADMIN);

        nothingWasWrittenToUsers();
        verify(audit).log(eq(2L), eq("ADMIN_PROTECTION_REFUSED"), eq("USER"), eq(1L), anyString(), eq(IP));
        verifyNoMoreInteractions(audit);
    }

    @Test
    void demotingOneOfTwoActiveAdminsIsAllowed() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        service.update(otherAdmin, 1, editForm("Admin", "admin@utm.my", Role.TECHNICIAN), IP);

        InOrder order = inOrder(userDao);
        order.verify(userDao).lockActiveAdminIds();
        order.verify(userDao).updateNameEmailRole(1L, "Admin", "admin@utm.my", Role.TECHNICIAN);
        verify(audit).log(2L, "USER_ROLE_CHANGED", "USER", 1L, "ADMIN -> TECHNICIAN", IP);
    }

    @Test
    void demotingAnAdminWhoIsAlreadyInactiveIsNotStoppedByTheCount() {
        stored(user(2, "Old Admin", "old@utm.my", Role.ADMIN, false));
        // Only one active admin is left, but the target is not that one.
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L));

        service.update(ADMIN, 2, editForm("Old Admin", "old@utm.my", Role.USER), IP);

        verify(userDao).updateNameEmailRole(2L, "Old Admin", "old@utm.my", Role.USER);
    }

    @Test
    void anAdminCannotChangeTheirOwnRole() {
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        assertThatThrownBy(() -> service.update(ADMIN, 1, editForm("Admin", "admin@utm.my", Role.TECHNICIAN), IP))
                .isInstanceOf(AdminRuleException.class)
                .hasMessage("You cannot change your own role. Ask another admin.");

        nothingWasWrittenToUsers();
        verify(audit).log(eq(1L), eq("ADMIN_PROTECTION_REFUSED"), eq("USER"), eq(1L), anyString(), eq(IP));
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anAdminCanStillChangeTheirOwnNameAndEmail() {
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));

        service.update(ADMIN, 1, editForm("Head Admin", "admin@utm.my", Role.ADMIN), IP);

        verify(userDao).updateNameEmailRole(1L, "Head Admin", "admin@utm.my", Role.ADMIN);
        verify(userDao, never()).lockActiveAdminIds();
        verify(audit).log(1L, "USER_UPDATED", "USER", 1L, "changed: name", IP);
    }

    // ---- the lock comes before the read ----

    @Test
    void updateThatCouldRemoveAnAdminLocksTheActiveAdminsBeforeItReadsTheTarget() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        service.update(otherAdmin, 1, editForm("Admin", "admin@utm.my", Role.TECHNICIAN), IP);

        // What decides the rule is read after the lock, never from a snapshot taken before it.
        InOrder order = inOrder(userDao);
        order.verify(userDao).lockActiveAdminIds();
        order.verify(userDao).findById(1L);
        order.verify(userDao).updateNameEmailRole(1L, "Admin", "admin@utm.my", Role.TECHNICIAN);
        verify(userDao).lockActiveAdminIds();
        verify(userDao).findById(1L);
    }

    @Test
    void updateLocksFirstWhateverTheTargetLooksLikeSoNoUnlockedReadDecidesWhetherToLock() {
        // A technician today; a concurrent edit could have made them an admin a moment ago.
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.update(ADMIN, 20, editForm("Farid", "farid@utm.my", Role.USER), IP);

        InOrder order = inOrder(userDao);
        order.verify(userDao).lockActiveAdminIds();
        order.verify(userDao).findById(20L);
    }

    @Test
    void updateThatKeepsOrGivesTheAdminRoleTakesNoLock() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.update(ADMIN, 20, editForm("Farid", "farid@utm.my", Role.ADMIN), IP);

        // The new role is ADMIN: no admin can be lost, so there is nothing to protect.
        verify(userDao, never()).lockActiveAdminIds();
    }

    @Test
    void deactivateLocksTheActiveAdminsBeforeItReadsTheTarget() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        service.deactivate(otherAdmin, 1, IP);

        InOrder order = inOrder(userDao);
        order.verify(userDao).lockActiveAdminIds();
        order.verify(userDao).findById(1L);
        order.verify(userDao).deactivate(1L);
        verify(userDao).lockActiveAdminIds();
        verify(userDao).findById(1L);
    }

    @Test
    void deactivateLocksFirstEvenForATargetThatIsNotAnAdmin() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));

        service.deactivate(ADMIN, 20, IP);

        InOrder order = inOrder(userDao);
        order.verify(userDao).lockActiveAdminIds();
        order.verify(userDao).findById(20L);
        order.verify(userDao).deactivate(20L);
    }

    @Test
    void aRefusedLastAdminRuleStillDecidesOnTheLockedCount() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L));

        assertThatThrownBy(() -> service.deactivate(otherAdmin, 1, IP)).isInstanceOf(AdminRuleException.class);
        assertThatThrownBy(() -> service.update(otherAdmin, 1, editForm("Admin", "admin@utm.my", Role.USER), IP))
                .isInstanceOf(AdminRuleException.class);

        // One lock per attempt, taken once and before the read; the count is not fetched a second time.
        verify(userDao, times(2)).lockActiveAdminIds();
        nothingWasWrittenToUsers();
    }

    // ---- deactivate and reactivate ----

    @Test
    void deactivateAndReactivateAreAudited() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));
        service.deactivate(ADMIN, 20, IP);
        verify(userDao).deactivate(20L);
        // Every deactivation locks the admin rows first, whoever the target turns out to be.
        verify(userDao).lockActiveAdminIds();
        verify(audit).log(1L, "USER_DEACTIVATED", "USER", 20L, null, IP);

        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, false));
        service.reactivate(ADMIN, 20, IP);
        verify(userDao).reactivate(20L);
        verify(audit).log(1L, "USER_REACTIVATED", "USER", 20L, null, IP);
    }

    @Test
    void deactivatingTheOnlyActiveAdminIsRefusedWritesNothingAndIsAudited() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L));

        assertThatThrownBy(() -> service.deactivate(otherAdmin, 1, IP))
                .isInstanceOf(AdminRuleException.class).hasMessage(LAST_ADMIN);

        nothingWasWrittenToUsers();
        verify(audit).log(eq(2L), eq("ADMIN_PROTECTION_REFUSED"), eq("USER"), eq(1L), anyString(), eq(IP));
        verifyNoMoreInteractions(audit);
    }

    @Test
    void deactivatingOneOfTwoActiveAdminsIsAllowed() {
        SessionUser otherAdmin = new SessionUser(2, "Second Admin", Role.ADMIN);
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        service.deactivate(otherAdmin, 1, IP);

        InOrder order = inOrder(userDao);
        order.verify(userDao).lockActiveAdminIds();
        order.verify(userDao).deactivate(1L);
        verify(audit).log(2L, "USER_DEACTIVATED", "USER", 1L, null, IP);
    }

    @Test
    void anAdminCannotDeactivateTheirOwnAccount() {
        stored(user(1, "Admin", "admin@utm.my", Role.ADMIN, true));
        when(userDao.lockActiveAdminIds()).thenReturn(List.of(1L, 2L));

        assertThatThrownBy(() -> service.deactivate(ADMIN, 1, IP))
                .isInstanceOf(AdminRuleException.class).hasMessage("You cannot deactivate your own account.");

        nothingWasWrittenToUsers();
        verify(audit).log(eq(1L), eq("ADMIN_PROTECTION_REFUSED"), eq("USER"), eq(1L), anyString(), eq(IP));
        verifyNoMoreInteractions(audit);
    }

    @Test
    void repeatingADeactivationOrReactivationChangesAndAuditsNothing() {
        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, false));
        service.deactivate(ADMIN, 20, IP);

        stored(user(20, "Farid", "farid@utm.my", Role.TECHNICIAN, true));
        service.reactivate(ADMIN, 20, IP);

        nothingWasWrittenToUsers();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    // ---- who may call, and transactions ----

    @Test
    void onlyAnAdminCanChangeAccountsEvenBehindTheRoleGuard() {
        stored(user(10, "Aina", "aina@utm.my", Role.USER, true));

        assertThatThrownBy(() -> service.create(TECH, createForm("Aina", "aina@utm.my", Role.ADMIN), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.update(TECH, 20, editForm("Farid", "farid@utm.my", Role.ADMIN), IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.deactivate(TECH, 10, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.reactivate(TECH, 10, IP)).isInstanceOf(ForbiddenException.class);

        nothingWasWrittenToUsers();
    }

    @Test
    void updateAndDeactivateRunInATransactionThatKeepsTheAuditOfARefusal() throws Exception {
        Transactional update = AdminUserServiceImpl.class
                .getMethod("update", SessionUser.class, long.class, AdminUserEditForm.class, String.class)
                .getAnnotation(Transactional.class);
        Transactional deactivate = AdminUserServiceImpl.class
                .getMethod("deactivate", SessionUser.class, long.class, String.class)
                .getAnnotation(Transactional.class);

        // The row lock of the last-admin check only holds inside a transaction, and an
        // AdminRuleException must not roll back the ADMIN_PROTECTION_REFUSED row written just before it.
        assertThat(update.noRollbackFor()).containsExactly(AdminRuleException.class);
        assertThat(deactivate.noRollbackFor()).containsExactly(AdminRuleException.class);
    }
}
