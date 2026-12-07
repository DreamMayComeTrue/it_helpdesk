package com.rootcause.fixdesk.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;

class DutyServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final UserDao userDao = mock(UserDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final DutyServiceImpl service = new DutyServiceImpl(userDao, audit);

    private void stored(SessionUser who, String status) {
        when(userDao.findDuty(who.id()))
                .thenReturn(Optional.of(new StaffDuty(who.id(), who.name(), who.role(), status, UPDATED)));
    }

    private void nothingChanged() {
        verify(userDao, never()).updateDutyStatus(anyLong(), any());
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    // ---- reading ----

    @Test
    void ownReadsTheActorsOwnStatus() {
        stored(TECH, "ON_DUTY");

        StaffDuty own = service.own(TECH);

        assertThat(own.id()).isEqualTo(20L);
        assertThat(own.dutyLabel()).isEqualTo("On duty");
        verify(userDao).findDuty(20L);
    }

    @Test
    void aUserHasNoDutyStatusEvenBehindTheRoleGuard() {
        stored(USER, "OFF_DUTY");

        assertThatThrownBy(() -> service.own(USER)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void theListOfAllActiveStaffIsForAdminsOnly() {
        List<StaffDuty> staff = List.of(new StaffDuty(20, "Farid", Role.TECHNICIAN, "BUSY", null));
        when(userDao.findActiveStaffDuty()).thenReturn(staff);

        assertThat(service.allActiveStaff(ADMIN)).isEqualTo(staff);
        assertThatThrownBy(() -> service.allActiveStaff(TECH)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.allActiveStaff(USER)).isInstanceOf(ForbiddenException.class);
        verify(userDao).findActiveStaffDuty();
    }

    // ---- setOwn ----

    @Test
    void aTechnicianSetsOnlyTheirOwnRowAndTheChangeIsAuditedWithOldAndNew() {
        stored(TECH, "ON_DUTY");
        when(userDao.updateDutyStatus(20, "ON_LEAVE")).thenReturn(1);

        service.setOwn(TECH, DutyStatus.ON_LEAVE, IP);

        verify(userDao).findDuty(20L);
        verify(userDao).updateDutyStatus(20L, "ON_LEAVE");
        verifyNoMoreInteractions(userDao);
        verify(audit).log(20L, "DUTY_STATUS_CHANGED", "USER", 20L, "ON_DUTY -> ON_LEAVE", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void whenTheGuardedUpdateChangesNoRowItIsNotFoundAndNothingIsAudited() {
        // A user, or an account deactivated a moment ago: the UPDATE only touches active staff.
        stored(USER, "OFF_DUTY");
        when(userDao.updateDutyStatus(10, "ON_DUTY")).thenReturn(0);

        assertThatThrownBy(() -> service.setOwn(USER, DutyStatus.ON_DUTY, IP)).isInstanceOf(NotFoundException.class);

        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    // ---- the status that is already set ----

    private void account(SessionUser who, boolean active) {
        when(userDao.findById(who.id())).thenReturn(Optional.of(new User(who.id(), who.name(),
                who.name().toLowerCase() + "@utm.my", "stored-hash", who.role(), active, "ON_DUTY", UPDATED)));
    }

    @Test
    void settingTheOwnStatusThatIsAlreadySetWritesAndAuditsNothing() {
        stored(TECH, "ON_DUTY");
        account(TECH, true);

        service.setOwn(TECH, DutyStatus.ON_DUTY, IP);

        nothingChanged();
    }

    @Test
    void anAdminSettingTheStatusSomeoneAlreadyHasWritesAndAuditsNothing() {
        stored(TECH, "BUSY");
        account(TECH, true);

        service.setFor(ADMIN, 20, DutyStatus.BUSY, IP);

        nothingChanged();
    }

    @Test
    void everyStatusIsLeftAloneWhenItIsSetAgainAndStillChangesToAnyOther() {
        account(TECH, true);
        for (DutyStatus current : DutyStatus.values()) {
            stored(TECH, current.name());
            service.setOwn(TECH, current, IP);
        }
        nothingChanged();

        stored(TECH, "ON_DUTY");
        when(userDao.updateDutyStatus(20, "BUSY")).thenReturn(1);
        service.setOwn(TECH, DutyStatus.BUSY, IP);

        verify(userDao).updateDutyStatus(20L, "BUSY");
        verify(audit).log(20L, "DUTY_STATUS_CHANGED", "USER", 20L, "ON_DUTY -> BUSY", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void anUnchangedStatusIsStillNotFoundForATargetThatIsNotActiveStaff() {
        // The guarded UPDATE does not run when nothing changes, so its rule is checked without it.
        SessionUser deactivated = new SessionUser(21, "Mei Ling", Role.TECHNICIAN);
        stored(USER, "OFF_DUTY");
        account(USER, true);
        stored(deactivated, "OFF_DUTY");
        account(deactivated, false);

        assertThatThrownBy(() -> service.setFor(ADMIN, 10, DutyStatus.OFF_DUTY, IP))
                .as("a user has no duty status").isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.setFor(ADMIN, 21, DutyStatus.OFF_DUTY, IP))
                .as("a deactivated technician").isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.setOwn(USER, DutyStatus.OFF_DUTY, IP)).isInstanceOf(NotFoundException.class);

        nothingChanged();
    }

    @Test
    void aMissingStatusIsRefused() {
        assertThatThrownBy(() -> service.setOwn(TECH, null, IP)).isInstanceOf(IllegalArgumentException.class);
        nothingChanged();
    }

    // ---- setFor ----

    @Test
    void anAdminSetsTheStatusOfAnotherStaffMember() {
        stored(TECH, "BUSY");
        when(userDao.updateDutyStatus(20, "OFF_DUTY")).thenReturn(1);

        service.setFor(ADMIN, 20, DutyStatus.OFF_DUTY, IP);

        verify(userDao).updateDutyStatus(20L, "OFF_DUTY");
        verify(audit).log(1L, "DUTY_STATUS_CHANGED", "USER", 20L, "BUSY -> OFF_DUTY", IP);
    }

    @Test
    void onlyAnAdminSetsTheStatusOfSomeoneElse() {
        stored(ADMIN, "ON_DUTY");

        assertThatThrownBy(() -> service.setFor(TECH, 1, DutyStatus.ON_LEAVE, IP))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.setFor(TECH, 20, DutyStatus.ON_LEAVE, IP))
                .as("not even their own, through the admin route").isInstanceOf(ForbiddenException.class);
        nothingChanged();
    }

    @Test
    void aTargetThatDoesNotExistOrIsNotActiveStaffIsNotFound() {
        when(userDao.findDuty(99)).thenReturn(Optional.empty());
        stored(USER, "OFF_DUTY");
        when(userDao.updateDutyStatus(10, "ON_DUTY")).thenReturn(0);

        assertThatThrownBy(() -> service.setFor(ADMIN, 99, DutyStatus.ON_DUTY, IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.setFor(ADMIN, 10, DutyStatus.ON_DUTY, IP))
                .isInstanceOf(NotFoundException.class);

        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    // ---- changes that follow from ticket work ----

    @Test
    void startingWorkMovesOnDutyToBusyAndIsAuditedWithTheTicket() {
        when(userDao.updateDutyStatusIfCurrent(20, "ON_DUTY", "BUSY")).thenReturn(1);

        assertThat(service.markBusyForWork(20, 20L, 7, IP)).isTrue();

        verify(userDao).updateDutyStatusIfCurrent(20L, "ON_DUTY", "BUSY");
        verifyNoMoreInteractions(userDao);
        verify(audit).log(20L, "DUTY_STATUS_AUTO", "USER", 20L, "ON_DUTY -> BUSY, ticket 7", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void startingWorkLeavesEveryOtherStatusAloneAndAuditsNothing() {
        // OFF_DUTY, ON_LEAVE or already BUSY: the guarded UPDATE matches no row.
        when(userDao.updateDutyStatusIfCurrent(20, "ON_DUTY", "BUSY")).thenReturn(0);

        assertThat(service.markBusyForWork(20, 20L, 7, IP)).isFalse();

        verify(userDao).updateDutyStatusIfCurrent(20L, "ON_DUTY", "BUSY");
        verifyNoMoreInteractions(userDao);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void theLastTicketDoneMovesBusyBackToOnDutyAndIsAudited() {
        when(userDao.updateDutyStatusIfCurrent(20, "BUSY", "ON_DUTY")).thenReturn(1);

        assertThat(service.releaseAfterWork(20, 1L, 7, IP)).isTrue();

        verify(userDao).updateDutyStatusIfCurrent(20L, "BUSY", "ON_DUTY");
        verifyNoMoreInteractions(userDao);
        verify(audit).log(1L, "DUTY_STATUS_AUTO", "USER", 20L, "BUSY -> ON_DUTY, ticket 7", IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aReleaseOfSomeoneWhoIsNotBusyChangesAndAuditsNothing() {
        when(userDao.updateDutyStatusIfCurrent(20, "BUSY", "ON_DUTY")).thenReturn(0);

        assertThat(service.releaseAfterWork(20, 1L, 7, IP)).isFalse();

        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void aReleaseAfterACancelHasNoActorAndNoAddress() {
        // The reporter cancelled: the system frees the technician after the commit.
        when(userDao.updateDutyStatusIfCurrent(20, "BUSY", "ON_DUTY")).thenReturn(1);

        assertThat(service.releaseAfterWork(20, null, 7, null)).isTrue();

        verify(audit).log(null, "DUTY_STATUS_AUTO", "USER", 20L, "BUSY -> ON_DUTY, ticket 7", null);
    }

    @Test
    void workNeverUsesTheUnguardedUpdate() {
        when(userDao.updateDutyStatusIfCurrent(anyLong(), anyString(), anyString())).thenReturn(1);

        service.markBusyForWork(20, 20L, 7, IP);
        service.releaseAfterWork(20, 20L, 7, IP);

        verify(userDao, never()).updateDutyStatus(anyLong(), any());
        verify(userDao, never()).findDuty(anyLong());
    }

    @Test
    void thereIsNowhereToPutAReasonForLeave() {
        assertThat(DutyForm.class.getDeclaredFields()).extracting(f -> f.getName())
                .filteredOn(name -> !name.equals("STATUS_REQUIRED")).containsExactly("status");
        assertThat(StaffDuty.class.getRecordComponents()).extracting(c -> c.getName())
                .containsExactly("id", "name", "role", "dutyStatus", "dutyUpdatedAt");
    }
}
