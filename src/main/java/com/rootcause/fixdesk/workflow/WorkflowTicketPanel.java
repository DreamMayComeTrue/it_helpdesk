package com.rootcause.fixdesk.workflow;

import java.util.Map;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketPagePanel;

import org.springframework.stereotype.Component;

/**
 * Module 4's part of the ticket page: the status actions this viewer may use and
 * the status timeline. The fragments are in templates/workflow/ticket-panel.html.
 * StatusService checks the view rule again, so a viewer who may not see the
 * ticket gets the 403 page and never a panel.
 */
@Component
public class WorkflowTicketPanel implements TicketPagePanel {

    /** The model attribute the ticket page looks for. */
    public static final String ATTRIBUTE = "workflowPanel";

    private final StatusService statusService;

    public WorkflowTicketPanel(StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * The empty forms are only a default: the ticket page merges these attributes, so a
     * form that came back from a redirect with its errors stays in the model.
     */
    @Override
    public Map<String, Object> attributes(SessionUser viewer, long ticketId, String ip) {
        return Map.of(
                ATTRIBUTE, statusService.panel(viewer, ticketId, ip),
                StatusController.STATUS_FORM, new StatusForm(),
                StatusController.REOPEN_FORM, new ReopenForm(),
                StatusController.RATE_FORM, new RateForm());
    }
}
