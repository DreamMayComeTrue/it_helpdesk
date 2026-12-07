package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.SessionAttribute;

/**
 * The AI actions page for technicians and admins (Module 3). It only lists what
 * was proposed: the page takes no parameters and has no form.
 */
@Controller
public class AiActionController {

    private static final String VIEW = "triage/ai-actions";

    private final AiActionService aiActionService;

    public AiActionController(AiActionService aiActionService) {
        this.aiActionService = aiActionService;
    }

    @GetMapping("/ai-actions")
    public String list(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("actions", aiActionService.visibleTo(me));
        return VIEW;
    }
}
