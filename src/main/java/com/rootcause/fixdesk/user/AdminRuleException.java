package com.rootcause.fixdesk.user;

/**
 * An admin action was refused by a protection rule: FixDesk must keep at least one
 * active admin, and an admin cannot deactivate or change the role of their own
 * account. The message is written for the admin and shown on the page.
 */
public class AdminRuleException extends RuntimeException {

    public AdminRuleException(String message) {
        super(message);
    }
}
