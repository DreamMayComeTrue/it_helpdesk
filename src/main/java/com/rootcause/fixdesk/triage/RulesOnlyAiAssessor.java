package com.rootcause.fixdesk.triage;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/** No model is asked: every ticket gets the rule-based result. */
@Component
public class RulesOnlyAiAssessor implements AiAssessor {

    @Override
    public Optional<Assessment> assess(TriageInput in, List<OpenTicketRef> openTickets) {
        return Optional.empty();
    }

    @Override
    public boolean usesOpenTickets() {
        return false;
    }
}
