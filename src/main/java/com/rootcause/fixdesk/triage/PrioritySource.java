package com.rootcause.fixdesk.triage;

/** The values of tickets.priority_source and ai_decisions.source: who decided the priority. */
public enum PrioritySource {

    /** The local model, after its reply passed validation. */
    AI,
    /** The rule-based score. */
    RULES,
    /** An admin's override. An automatic assessment never replaces it. */
    ADMIN
}
