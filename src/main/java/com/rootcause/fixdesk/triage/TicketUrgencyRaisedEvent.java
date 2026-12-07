package com.rootcause.fixdesk.triage;

/**
 * Published when an assessment raised the urgency of a ticket, after that
 * assessment was committed. It is published outside a transaction, so a listener
 * uses a plain {@code @EventListener}. Module 5 starts its alerts from it.
 * Carries the id, the level and a flag only, never ticket text.
 *
 * @param level    ACCESS_CRITICAL or LIFE_SAFETY
 * @param verified false for a life-safety ticket whose text does not confirm the reporter's answer
 */
public record TicketUrgencyRaisedEvent(long ticketId, String level, boolean verified) {
}
