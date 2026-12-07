package com.rootcause.fixdesk.triage;

/**
 * The outcome of assessing one ticket, from the rules or from the model.
 *
 * @param score               0 to 100, without any bonus for waiting time: that is added when the queue is shown
 * @param reason              one short sentence for staff, at most 200 characters
 * @param dangerNow           key 1 for life safety: the text says a person is in danger at this moment
 * @param soleAccessLost      key 1 for access critical: the fault removes the only way to reach a place
 * @param modelOrNull         the model that answered, or null for the rules
 * @param duplicateOfOrNull   an open ticket the model named as the same fault, or null
 */
public record Assessment(Priority priority, int score, String reason, boolean dangerNow, boolean soleAccessLost,
                         PrioritySource source, String modelOrNull, Long duplicateOfOrNull) {
}
