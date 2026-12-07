package com.rootcause.fixdesk.user;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminUserServiceImpl implements AdminUserService {

    static final String LAST_ADMIN = "FixDesk must keep at least one active admin.";
    static final String OWN_ROLE = "You cannot change your own role. Ask another admin.";
    static final String OWN_ACCOUNT = "You cannot deactivate your own account.";

    private static final String ENTITY = "USER";
    /** Column sizes: users.name is VARCHAR(100), users.email is VARCHAR(150). */
    private static final int NAME_MAX = 100;
    private static final int EMAIL_MAX = 150;

    private final UserDao userDao;
    private final PasswordService passwordService;
    private final AuditService auditService;

    public AdminUserServiceImpl(UserDao userDao, PasswordService passwordService, AuditService auditService) {
        this.userDao = userDao;
        this.passwordService = passwordService;
        this.auditService = auditService;
    }

    @Override
    public List<UserSummary> list() {
        return userDao.findAll().stream()
                .map(user -> new UserSummary(user.id(), user.name(), user.email(), user.role(), user.active(),
                        user.dutyStatus(), user.createdAt()))
                .toList();
    }

    @Override
    public AdminUserEditForm editForm(long userId) {
        User user = load(userId);
        AdminUserEditForm form = new AdminUserEditForm();
        form.setName(user.name());
        form.setEmail(user.email());
        form.setRole(user.role());
        return form;
    }

    @Override
    public long create(SessionUser actor, AdminUserCreateForm form, String ip) {
        requireAdmin(actor);
        String name = text(form.getName(), NAME_MAX, "name");
        String email = normaliseEmail(form.getEmail());
        Role role = chosen(form.getRole());
        if (passwordService.validate(form.getPassword()).isPresent()) {
            throw new IllegalArgumentException("Password breaks the length rule");
        }
        if (userDao.existsByEmail(email)) {
            throw new EmailAlreadyUsedException();
        }
        long id;
        try {
            id = userDao.insert(name, email, passwordService.hash(form.getPassword()), role);
        } catch (DuplicateKeyException e) {
            // The same email was registered at the same moment.
            throw new EmailAlreadyUsedException();
        }
        auditService.log(actor.id(), "USER_CREATED", ENTITY, id, email + " role=" + role.name(), ip);
        return id;
    }

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = AdminRuleException.class)
    public boolean update(SessionUser actor, long userId, AdminUserEditForm form, String ip) {
        requireAdmin(actor);
        Role role = chosen(form.getRole());
        // Any role but ADMIN could take an admin away. The lock comes before the target is
        // read, so the rule below decides on rows no other transaction can change meanwhile.
        boolean couldRemoveAnAdmin = role != Role.ADMIN;
        List<Long> activeAdmins = couldRemoveAnAdmin ? userDao.lockActiveAdminIds() : List.of();
        User target = load(userId);
        String name = text(form.getName(), NAME_MAX, "name");
        String email = normaliseEmail(form.getEmail());
        boolean roleChanges = role != target.role();

        if (roleChanges && target.id() == actor.id()) {
            refuse(actor, userId, "own role change", OWN_ROLE, ip);
        }
        if (couldRemoveAnAdmin && target.active() && target.role() == Role.ADMIN) {
            requireAnotherActiveAdmin(actor, userId, activeAdmins, "demote last active admin", ip);
        }
        if (userDao.existsByEmailForOtherUser(email, userId)) {
            throw new EmailAlreadyUsedException();
        }

        List<String> changed = new ArrayList<>();
        if (!name.equals(target.name())) {
            changed.add("name");
        }
        if (!email.equals(target.email())) {
            changed.add("email");
        }
        if (roleChanges) {
            changed.add("role");
        }
        if (changed.isEmpty()) {
            // Saved without changing anything: no write, so nothing to audit.
            return false;
        }

        try {
            userDao.updateNameEmailRole(userId, name, email, role);
        } catch (DuplicateKeyException e) {
            // Another account took the email between the check above and this UPDATE.
            throw new EmailAlreadyUsedException();
        }
        if (role == Role.USER && target.role().isStaff()) {
            // No longer staff: the voice PIN goes, and the escalation ladder must not contact them.
            userDao.clearStaffFields(userId);
        }
        // Field names only: the values are in the users table, not in the log.
        auditService.log(actor.id(), "USER_UPDATED", ENTITY, userId, "changed: " + String.join(", ", changed), ip);
        if (roleChanges) {
            auditService.log(actor.id(), "USER_ROLE_CHANGED", ENTITY, userId,
                    target.role().name() + " -> " + role.name(), ip);
        }
        return true;
    }

    @Override
    @Transactional(noRollbackFor = AdminRuleException.class)
    public void deactivate(SessionUser actor, long userId, String ip) {
        requireAdmin(actor);
        // Locked before the target is read: whether it is an active admin is then decided
        // on rows no other transaction can change meanwhile.
        List<Long> activeAdmins = userDao.lockActiveAdminIds();
        User target = load(userId);
        if (target.id() == actor.id()) {
            refuse(actor, userId, "own deactivation", OWN_ACCOUNT, ip);
        }
        if (!target.active()) {
            // Already deactivated (a repeated click): nothing changes, so nothing to audit.
            return;
        }
        if (target.role() == Role.ADMIN) {
            requireAnotherActiveAdmin(actor, userId, activeAdmins, "deactivate last active admin", ip);
        }
        userDao.deactivate(userId);
        auditService.log(actor.id(), "USER_DEACTIVATED", ENTITY, userId, null, ip);
    }

    @Override
    public void reactivate(SessionUser actor, long userId, String ip) {
        requireAdmin(actor);
        User target = load(userId);
        if (target.active()) {
            return;
        }
        userDao.reactivate(userId);
        auditService.log(actor.id(), "USER_REACTIVATED", ENTITY, userId, null, ip);
    }

    /**
     * The active admin rows stay locked until the transaction ends, so two admins who demote
     * or deactivate each other at the same moment cannot both pass this check.
     *
     * @param lockedActiveAdmins what {@code lockActiveAdminIds()} returned before the target was read
     */
    private void requireAnotherActiveAdmin(SessionUser actor, long targetId, List<Long> lockedActiveAdmins,
                                           String attempt, String ip) {
        if (lockedActiveAdmins.size() <= 1) {
            refuse(actor, targetId, attempt, LAST_ADMIN, ip);
        }
    }

    /** Records the refused attempt, then tells the admin why. Nothing has been written to users yet. */
    private void refuse(SessionUser actor, long targetId, String attempt, String message, String ip) {
        auditService.log(actor.id(), "ADMIN_PROTECTION_REFUSED", ENTITY, targetId, attempt, ip);
        throw new AdminRuleException(message);
    }

    /** RoleGuard already keeps other roles off /admin/**; this is the second lock. */
    private static void requireAdmin(SessionUser actor) {
        if (actor == null || !actor.isAdmin()) {
            throw new ForbiddenException("Only admins manage users");
        }
    }

    private User load(long userId) {
        return userDao.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
    }

    /** Trimmed text that is not empty and fits its column; the controller has already told the admin why. */
    private static String text(String value, int max, String field) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty() || trimmed.length() > max) {
            throw new IllegalArgumentException("User " + field + " is missing or too long");
        }
        return trimmed;
    }

    /** The same rule as login and registration: trimmed and lower case. */
    private static String normaliseEmail(String email) {
        String key = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty() || key.length() > EMAIL_MAX) {
            throw new IllegalArgumentException("User email is missing or too long");
        }
        return key;
    }

    private static Role chosen(Role role) {
        if (role == null) {
            throw new IllegalArgumentException("No role chosen");
        }
        return role;
    }
}
