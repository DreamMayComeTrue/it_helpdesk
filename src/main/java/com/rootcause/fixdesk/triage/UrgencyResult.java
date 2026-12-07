package com.rootcause.fixdesk.triage;

/**
 * The urgency of a ticket after the two-key rule.
 *
 * @param verified for LIFE_SAFETY: the text confirms the reporter's "in danger" answer.
 *                 An unverified life-safety ticket still counts as life safety.
 *                 Always true for ACCESS_CRITICAL and false for NONE.
 */
public record UrgencyResult(UrgencyLevel level, boolean verified) {

    public static final UrgencyResult NONE = new UrgencyResult(UrgencyLevel.NONE, false);
}
