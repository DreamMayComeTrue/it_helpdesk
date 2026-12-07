package com.rootcause.fixdesk.user;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.security.LoginRateLimiter;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.security.VoicePinPolicy;

import org.springframework.stereotype.Service;

@Service
public class ProfileServiceImpl implements ProfileService {

    private static final String ENTITY = "USER";

    private final UserDao userDao;
    private final PasswordService passwordService;
    private final LoginRateLimiter rateLimiter;
    private final VoicePinPolicy voicePinPolicy;
    private final AuditService auditService;

    public ProfileServiceImpl(UserDao userDao, PasswordService passwordService, LoginRateLimiter rateLimiter,
                              VoicePinPolicy voicePinPolicy, AuditService auditService) {
        this.userDao = userDao;
        this.passwordService = passwordService;
        this.rateLimiter = rateLimiter;
        this.voicePinPolicy = voicePinPolicy;
        this.auditService = auditService;
    }

    @Override
    public ProfileView view(SessionUser actor) {
        return userDao.findProfile(actor.id()).orElseThrow(() -> new NotFoundException("User not found"));
    }

    @Override
    public PasswordChangeResult changePassword(SessionUser actor, String currentPassword, String newPassword,
                                               String ip) {
        User user = load(actor);
        if (rateLimiter.isLocked(user.email(), ip)) {
            // Locked: the password is not even looked at, so a lock cannot be used to keep guessing.
            auditService.log(actor.id(), "PASSWORD_CHANGE_LOCKED", ENTITY, actor.id(), null, ip);
            return PasswordChangeResult.LOCKED;
        }
        if (!passwordService.matches(currentPassword, user.passwordHash())) {
            rateLimiter.record(user.email(), ip, false);
            auditService.log(actor.id(), "PASSWORD_CHANGE_FAILED", ENTITY, actor.id(), null, ip);
            return PasswordChangeResult.WRONG_CURRENT;
        }
        if (newPassword != null && newPassword.equals(currentPassword)) {
            return PasswordChangeResult.SAME_AS_OLD;
        }
        if (passwordService.validate(newPassword).isPresent()) {
            throw new IllegalArgumentException("Password breaks the length rule");
        }
        userDao.updatePasswordHash(actor.id(), passwordService.hash(newPassword));
        rateLimiter.record(user.email(), ip, true);
        auditService.log(actor.id(), "PASSWORD_CHANGED", ENTITY, actor.id(), null, ip);
        return PasswordChangeResult.CHANGED;
    }

    @Override
    public VoicePinResult setVoicePin(SessionUser actor, String currentPassword, String pin, String ip) {
        User user = loadStaff(actor);
        if (rateLimiter.isLocked(user.email(), ip)) {
            auditService.log(actor.id(), "VOICE_PIN_SET_LOCKED", ENTITY, actor.id(), null, ip);
            return VoicePinResult.LOCKED;
        }
        if (!passwordService.matches(currentPassword, user.passwordHash())) {
            rateLimiter.record(user.email(), ip, false);
            auditService.log(actor.id(), "VOICE_PIN_SET_FAILED", ENTITY, actor.id(), null, ip);
            return VoicePinResult.WRONG_PASSWORD;
        }
        if (voicePinPolicy.validate(pin).isPresent()) {
            throw new IllegalArgumentException("PIN breaks the PIN rule");
        }
        // Hashed like a password: the PIN itself is never stored, logged or shown again.
        userDao.updateVoicePinHash(actor.id(), passwordService.hash(pin));
        rateLimiter.record(user.email(), ip, true);
        auditService.log(actor.id(), "VOICE_PIN_SET", ENTITY, actor.id(), null, ip);
        return VoicePinResult.SET;
    }

    @Override
    public void clearVoicePin(SessionUser actor, String ip) {
        loadStaff(actor);
        userDao.updateVoicePinHash(actor.id(), null);
        auditService.log(actor.id(), "VOICE_PIN_CLEARED", ENTITY, actor.id(), null, ip);
    }

    private User load(SessionUser actor) {
        return userDao.findById(actor.id()).filter(User::active)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    /** The role as the database has it now, not the copy in the session: only staff have a voice PIN. */
    private User loadStaff(SessionUser actor) {
        User user = load(actor);
        if (!user.role().isStaff()) {
            throw new ForbiddenException("Only staff have a voice PIN");
        }
        return user;
    }
}
