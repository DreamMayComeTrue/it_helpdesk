package com.rootcause.fixdesk.triage;

import java.time.LocalDateTime;

/**
 * One row of ai_decisions: what an assessment or an admin decided for a ticket,
 * and why. Rows are only ever added, so the list is the history of the priority.
 *
 * @param reason the model's sentence, the rules' fixed text or the admin's reason; show it as text only
 * @param model  the model that answered; null for the rules and for an admin
 */
public record AiDecision(long id, String priority, int score, String reason, Boolean dangerNow,
                         Boolean soleAccessLost, String source, String model, LocalDateTime createdAt) {
}
