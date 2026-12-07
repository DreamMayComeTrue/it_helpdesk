package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.SessionAttribute;

/**
 * The ticket queue for technicians and admins (Module 3). The page takes no
 * parameters: which tickets it lists and in which order is decided by the
 * service for the person in the session.
 */
@Controller
public class QueueController {

    private static final String QUEUE_VIEW = "triage/queue";

    private final QueueService queueService;

    public QueueController(QueueService queueService) {
        this.queueService = queueService;
    }

    @GetMapping("/triage/queue")
    public String queue(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("queue", queueService.queue(me));
        return QUEUE_VIEW;
    }
}
