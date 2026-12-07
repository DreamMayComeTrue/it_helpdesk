package com.rootcause.fixdesk.triage;

import java.util.Map;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketPagePanel;

import org.springframework.stereotype.Component;

/**
 * Module 3's part of the ticket page: the assessment card, for technicians and
 * admins. The fragment is in templates/triage/ticket-panel.html. The reporter gets
 * no attribute, so the ticket page leaves the card out. QueueService checks the
 * view rule again, so a staff member who may not see the ticket gets the 403 page
 * and never a card.
 */
@Component
public class TriageTicketPanel implements TicketPagePanel {

    /** The model attribute the ticket page looks for. */
    public static final String ATTRIBUTE = "triagePanel";

    private final QueueService queueService;

    public TriageTicketPanel(QueueService queueService) {
        this.queueService = queueService;
    }

    @Override
    public Map<String, Object> attributes(SessionUser viewer, long ticketId, String ip) {
        return queueService.assessmentFor(viewer, ticketId, ip)
                .<Map<String, Object>>map(view -> Map.of(ATTRIBUTE, view))
                .orElseGet(Map::of);
    }
}
