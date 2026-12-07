package com.rootcause.fixdesk.user;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * The logged-in user's own account (Module 1). No method takes a user id: the
 * account is always the actor's, so nobody can read or change someone else's.
 */
public interface ProfileService {

    enum PasswordChangeResult { CHANGED, WRONG_CURRENT, LOCKED, SAME_AS_OLD }

    enum VoicePinResult { SET, WRONG_PASSWORD, LOCKED }

    /**
     * The actor's own profile data.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException when the account no longer exists
     */
    ProfileView view(SessionUser actor);

    /**
     * Changes the actor's own password. The current password is required, and wrong
     * guesses count toward the same email + IP lock as failed logins.
     *
     * @throws IllegalArgumentException when the new password breaks the length rule
     *                                  (the controller has already told the user why)
     */
    PasswordChangeResult changePassword(SessionUser actor, String currentPassword, String newPassword, String ip);

    /**
     * Sets the voice PIN a technician or admin says on a call before an action is
     * approved. The current password is required, with the same lock as above. Only a
     * BCrypt hash of the PIN is stored.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not staff
     * @throws IllegalArgumentException when the PIN breaks the PIN rule
     *                                  (the controller has already told the user why)
     */
    VoicePinResult setVoicePin(SessionUser actor, String currentPassword, String pin, String ip);

    /**
     * Removes the actor's voice PIN.
     *
     * @throws com.rootcause.fixdesk.common.ForbiddenException when the actor is not staff
     */
    void clearVoicePin(SessionUser actor, String ip);
}
