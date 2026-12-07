package com.rootcause.fixdesk.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.config.AppProperties;
import com.rootcause.fixdesk.security.LoginRateLimiter;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.security.VoicePinPolicy;
import com.rootcause.fixdesk.security.VoicePinProperties;
import com.rootcause.fixdesk.user.ProfileService.PasswordChangeResult;
import com.rootcause.fixdesk.user.ProfileService.VoicePinResult;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.Invocation;

class ProfileServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final String EMAIL = "farid@utm.my";
    private static final String STORED_HASH = "stored-hash";
    private static final String CURRENT = "current-secret-pw";
    private static final String NEW = "brand-new-secret-pw";
    private static final String NEW_HASH = "hash-of-the-new-one";
    private static final String PIN = "482913";
    private static final String PIN_HASH = "hash-of-the-pin";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 12, 1, 9, 0);

    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);

    private final UserDao userDao = mock(UserDao.class);
    private final PasswordService passwords = mock(PasswordService.class);
    private final LoginRateLimiter limiter = mock(LoginRateLimiter.class);
    private final AuditService audit = mock(AuditService.class);
    /** The real rule with the default limits: 6 to 8 digits. */
    private final VoicePinPolicy pinPolicy = new VoicePinPolicy(new VoicePinProperties(6, 8));
    private final ProfileServiceImpl service = new ProfileServiceImpl(userDao, passwords, limiter, pinPolicy, audit);

    private void stored(SessionUser who, boolean active) {
        stored(who, who.role(), active);
    }

    /** The account as the database has it; its role may differ from the copy in the session. */
    private void stored(SessionUser who, Role roleInDatabase, boolean active) {
        when(userDao.findById(who.id())).thenReturn(Optional.of(
                new User(who.id(), who.name(), EMAIL, STORED_HASH, roleInDatabase, active, "OFF_DUTY", CREATED)));
    }

    private void currentPasswordIsRight() {
        when(passwords.matches(CURRENT, STORED_HASH)).thenReturn(true);
        when(passwords.validate(anyString())).thenReturn(Optional.empty());
        when(passwords.hash(NEW)).thenReturn(NEW_HASH);
        when(passwords.hash(PIN)).thenReturn(PIN_HASH);
    }

    private void nothingWasStored() {
        verify(userDao, never()).updatePasswordHash(anyLong(), any());
        verify(userDao, never()).updateVoicePinHash(anyLong(), any());
    }

    /** Whatever a test did, no argument of any audit call carries a secret that was typed in or stored. */
    @AfterEach
    void noAuditArgumentCarriesASecret() {
        for (Invocation call : mockingDetails(audit).getInvocations()) {
            for (Object argument : call.getArguments()) {
                if (argument instanceof String text) {
                    assertThat(text).as(call.toString()).doesNotContain(CURRENT).doesNotContain(NEW)
                            .doesNotContain(STORED_HASH).doesNotContain(NEW_HASH)
                            .doesNotContain(PIN).doesNotContain(PIN_HASH);
                }
            }
        }
    }

    // ---- view ----

    @Test
    void viewReadsTheActorsOwnProfile() {
        ProfileView profile = new ProfileView(20, "Farid", EMAIL, Role.TECHNICIAN, "ON_DUTY", true, CREATED);
        when(userDao.findProfile(20)).thenReturn(Optional.of(profile));

        assertThat(service.view(TECH)).isEqualTo(profile);
        assertThat(profile.dutyLabel()).isEqualTo("On duty");
        verify(userDao).findProfile(20L);
    }

    @Test
    void viewOfAnAccountThatIsGoneIsNotFound() {
        when(userDao.findProfile(20)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.view(TECH)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theProfileCarriesNoHashOnlyWhetherAPinExists() {
        assertThat(ProfileView.class.getRecordComponents()).extracting(c -> c.getName())
                .containsExactly("id", "name", "email", "role", "dutyStatus", "hasVoicePin", "createdAt");
    }

    // ---- changePassword ----

    @Test
    void theRightCurrentPasswordStoresTheNewHashAndIsAudited() {
        stored(USER, true);
        currentPasswordIsRight();

        assertThat(service.changePassword(USER, CURRENT, NEW, IP)).isEqualTo(PasswordChangeResult.CHANGED);

        verify(userDao).updatePasswordHash(10L, NEW_HASH);
        verify(limiter).record(EMAIL, IP, true);
        verify(audit).log(10L, "PASSWORD_CHANGED", "USER", 10L, null, IP);
    }

    @Test
    void aWrongCurrentPasswordChangesNothingCountsAsAFailedAttemptAndIsAudited() {
        stored(USER, true);
        when(passwords.matches("a-wrong-guess", STORED_HASH)).thenReturn(false);

        assertThat(service.changePassword(USER, "a-wrong-guess", NEW, IP))
                .isEqualTo(PasswordChangeResult.WRONG_CURRENT);

        nothingWasStored();
        verify(passwords, never()).hash(any());
        verify(limiter).record(EMAIL, IP, false);
        verify(audit).log(10L, "PASSWORD_CHANGE_FAILED", "USER", 10L, null, IP);
    }

    @Test
    void aLockedEmailAndIpPairIsRefusedWithoutLookingAtThePassword() {
        stored(USER, true);
        when(limiter.isLocked(EMAIL, IP)).thenReturn(true);

        assertThat(service.changePassword(USER, CURRENT, NEW, IP)).isEqualTo(PasswordChangeResult.LOCKED);

        verify(passwords, never()).matches(any(), any());
        nothingWasStored();
        verify(limiter, never()).record(any(), any(), anyBoolean());
        // The refused attempt is on record, as a locked login is.
        verify(audit).log(10L, "PASSWORD_CHANGE_LOCKED", "USER", 10L, null, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void theSamePasswordAgainIsRefused() {
        stored(USER, true);
        currentPasswordIsRight();

        assertThat(service.changePassword(USER, CURRENT, CURRENT, IP)).isEqualTo(PasswordChangeResult.SAME_AS_OLD);

        nothingWasStored();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void aNewPasswordThatBreaksTheLengthRuleIsRefusedEvenWhenTheControllerMissedIt() {
        stored(USER, true);
        when(passwords.matches(CURRENT, STORED_HASH)).thenReturn(true);
        when(passwords.validate("short")).thenReturn(Optional.of("Password must be at least 8 characters."));

        assertThatThrownBy(() -> service.changePassword(USER, CURRENT, "short", IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasStored();
    }

    @Test
    void anAccountThatWasDeactivatedCannotChangeItsPasswordOrPin() {
        stored(TECH, false);

        assertThatThrownBy(() -> service.changePassword(TECH, CURRENT, NEW, IP))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.setVoicePin(TECH, CURRENT, PIN, IP)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.clearVoicePin(TECH, IP)).isInstanceOf(NotFoundException.class);

        nothingWasStored();
    }

    // ---- setVoicePin ----

    @Test
    void aTechnicianWithTheRightPasswordStoresAHashOfThePinAndTheAuditHasNoDetail() {
        stored(TECH, true);
        currentPasswordIsRight();

        assertThat(service.setVoicePin(TECH, CURRENT, PIN, IP)).isEqualTo(VoicePinResult.SET);

        verify(userDao).updateVoicePinHash(20L, PIN_HASH);
        verify(userDao, never()).updateVoicePinHash(anyLong(), eq(PIN));
        verify(limiter).record(EMAIL, IP, true);
        verify(audit).log(20L, "VOICE_PIN_SET", "USER", 20L, null, IP);
    }

    @Test
    void theStoredPinIsABcryptHashNotThePin() {
        // The real hashing this time: what reaches the DAO must be BCrypt output that matches the PIN.
        PasswordService bcrypt = new PasswordService(
                new AppProperties(new AppProperties.Uploads("uploads"), new AppProperties.Security(5, 15, 8)));
        ProfileServiceImpl hashing = new ProfileServiceImpl(userDao, bcrypt, limiter, pinPolicy, audit);
        when(userDao.findById(1L)).thenReturn(Optional.of(new User(1, "Admin", EMAIL, bcrypt.hash(CURRENT),
                Role.ADMIN, true, "ON_DUTY", CREATED)));

        assertThat(hashing.setVoicePin(ADMIN, CURRENT, PIN, IP)).isEqualTo(VoicePinResult.SET);

        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(userDao).updateVoicePinHash(eq(1L), stored.capture());
        assertThat(stored.getValue()).startsWith("$2").isNotEqualTo(PIN);
        assertThat(bcrypt.matches(PIN, stored.getValue())).isTrue();
        verify(audit).log(1L, "VOICE_PIN_SET", "USER", 1L, null, IP);
    }

    @Test
    void aWrongPasswordStoresNoPinCountsAsAFailedAttemptAndIsAudited() {
        stored(TECH, true);
        when(passwords.matches("a-wrong-guess", STORED_HASH)).thenReturn(false);

        assertThat(service.setVoicePin(TECH, "a-wrong-guess", PIN, IP)).isEqualTo(VoicePinResult.WRONG_PASSWORD);

        nothingWasStored();
        verify(passwords, never()).hash(any());
        verify(limiter).record(EMAIL, IP, false);
        verify(audit).log(20L, "VOICE_PIN_SET_FAILED", "USER", 20L, null, IP);
    }

    @Test
    void aLockedPairCannotSetAPin() {
        stored(TECH, true);
        when(limiter.isLocked(EMAIL, IP)).thenReturn(true);

        assertThat(service.setVoicePin(TECH, CURRENT, PIN, IP)).isEqualTo(VoicePinResult.LOCKED);

        verify(passwords, never()).matches(any(), any());
        nothingWasStored();
        verify(limiter, never()).record(any(), any(), anyBoolean());
        verify(audit).log(20L, "VOICE_PIN_SET_LOCKED", "USER", 20L, null, IP);
        verifyNoMoreInteractions(audit);
    }

    @Test
    void aPinThatBreaksTheRuleIsRefusedEvenWhenTheControllerMissedIt() {
        stored(TECH, true);
        currentPasswordIsRight();

        for (String weak : new String[] {"123456", "111111", "12345", "12a456", "123456789"}) {
            assertThatThrownBy(() -> service.setVoicePin(TECH, CURRENT, weak, IP))
                    .as(weak).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> service.setVoicePin(TECH, CURRENT, null, IP))
                .isInstanceOf(IllegalArgumentException.class);

        nothingWasStored();
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void onlyStaffHaveAVoicePinAndTheRoleIsReadFromTheDatabase() {
        stored(USER, true);
        // The session still says TECHNICIAN, but the database says USER (demoted a moment ago).
        stored(TECH, Role.USER, true);
        currentPasswordIsRight();

        assertThatThrownBy(() -> service.setVoicePin(USER, CURRENT, PIN, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.setVoicePin(TECH, CURRENT, PIN, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.clearVoicePin(USER, IP)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.clearVoicePin(TECH, IP)).isInstanceOf(ForbiddenException.class);

        nothingWasStored();
        verify(passwords, never()).matches(any(), any());
    }

    // ---- clearVoicePin ----

    @Test
    void clearingStoresNoPinAndIsAudited() {
        stored(TECH, true);

        service.clearVoicePin(TECH, IP);

        verify(userDao).updateVoicePinHash(20L, null);
        verify(audit).log(20L, "VOICE_PIN_CLEARED", "USER", 20L, null, IP);
    }

    // ---- audit detail ----

    @Test
    void noAuditDetailCarriesAPasswordAPinOrAHash() {
        stored(TECH, true);
        currentPasswordIsRight();

        service.changePassword(TECH, "a-wrong-guess", NEW, IP);
        service.changePassword(TECH, CURRENT, NEW, IP);
        service.setVoicePin(TECH, "a-wrong-guess", PIN, IP);
        service.setVoicePin(TECH, CURRENT, PIN, IP);
        service.clearVoicePin(TECH, IP);

        ArgumentCaptor<String> action = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit, times(5)).log(eq(20L), action.capture(), eq("USER"), eq(20L), detail.capture(), eq(IP));
        assertThat(action.getAllValues()).containsExactly("PASSWORD_CHANGE_FAILED", "PASSWORD_CHANGED",
                "VOICE_PIN_SET_FAILED", "VOICE_PIN_SET", "VOICE_PIN_CLEARED");
        assertThat(detail.getAllValues()).containsOnlyNulls();
    }
}
