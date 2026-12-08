package com.rootcause.fixdesk.comment;

import java.util.Map;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketPagePanel;

import org.springframework.stereotype.Component;

/**
 * Module 5's part of the ticket page: the comment thread and, for whoever may
 * post, the form. The fragment is in templates/comment/ticket-panel.html.
 * CommentService checks the view rule again, so a viewer who may not see the
 * ticket gets the 403 page and never a thread.
 */
@Component
public class CommentTicketPanel implements TicketPagePanel {

    /** The model attribute the ticket page looks for. */
    public static final String ATTRIBUTE = "commentPanel";

    private final CommentService commentService;

    public CommentTicketPanel(CommentService commentService) {
        this.commentService = commentService;
    }

    /**
     * The empty form is only a default: the ticket page merges these attributes, so a
     * form that came back from a redirect with its errors stays in the model.
     */
    @Override
    public Map<String, Object> attributes(SessionUser viewer, long ticketId, String ip) {
        return Map.of(
                ATTRIBUTE, commentService.panel(viewer, ticketId, ip),
                CommentController.COMMENT_FORM, new CommentForm());
    }
}
