package com.rootcause.fixdesk.audit;

import java.time.LocalDateTime;

/**
 * One row of ai_decisions on the audit history of a ticket.
 *
 * @param reason         the model's sentence, the rules' text or an admin's reason: th:text only
 * @param source         AI, RULES or ADMIN
 * @param model          the model that answered; null for the rules and for an admin
 * @param dangerNow      null when it was not worked out
 * @param soleAccessLost null when it was not worked out
 */
public record DecisionRow(LocalDateTime createdAt, String priority, int score, String reason, String source,
                          String model, Boolean dangerNow, Boolean soleAccessLost) {
}
