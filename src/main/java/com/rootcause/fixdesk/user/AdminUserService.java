package com.rootcause.fixdesk.user;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * Admin user management (Module 1). Accounts are never deleted: they are
 * deactivated and can be reactivated. FixDesk always keeps at least one active admin.
 */
public interface AdminUserService {

    /** Every account, admins first, then technicians, then users. */
    List<UserSummary> list();

    /**
     * The current name, email and role of an account, for the edit form.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException when the account does not exist
     */
    AdminUserEditForm editForm(long userId);

    /**
     * Creates an active account with the chosen role.
     *
     * @return the new user's id
     * @throws EmailAlreadyUsedException when the email already has an account
     * @throws IllegalArgumentException  when a value is missing or breaks a length rule
     *                                   (the controller has already told the admin why)
     */
    long create(SessionUser actor, AdminUserCreateForm form, String ip);

    /**
     * Changes name, email and role. Nothing else can be changed here.
     *
     * @return true when something was changed; false when the form held what was already
     *         stored, so nothing was written or audited
     * @throws EmailAlreadyUsedException when another account already has the email
     * @throws AdminRuleException        when the actor changes their own role, or the change would
     *                                   leave FixDesk without an active admin (audited)
     */
    boolean update(SessionUser actor, long userId, AdminUserEditForm form, String ip);

    /**
     * Stops the account from logging in and ends its sessions on their next request.
     *
     * @throws AdminRuleException when the actor deactivates their own account, or the target is
     *                            the last active admin (audited)
     */
    void deactivate(SessionUser actor, long userId, String ip);

    /** Lets a deactivated account log in again. */
    void reactivate(SessionUser actor, long userId, String ip);
}
