package com.rootcause.fixdesk.triage;

/**
 * The two "key 1" answers stored on a ticket by its last assessment.
 * Both are null while the ticket waits for its first assessment.
 */
public record UrgencyFlags(Boolean dangerNow, Boolean soleAccessLost) {

    public static final UrgencyFlags UNKNOWN = new UrgencyFlags(null, null);
}
