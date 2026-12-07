package com.rootcause.fixdesk.common;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * TEMPORARY. Placeholders for the start pages of modules that are not built yet,
 * so login leads somewhere. When a module's real controller maps one of these
 * URLs, delete that one method here (two controllers on the same URL stop the
 * application from starting). Delete this class once every method is gone.
 */
@Controller
public class ComingSoonController {

    // Module 3 (AI triage and assignment) replaces this.
    @GetMapping("/triage/queue")
    public String queue(Model model) {
        return page(model, "Ticket Queue");
    }


    // Module 7 (reports and dashboard) replaces this.
    @GetMapping("/reports")
    public String dashboard(Model model) {
        return page(model, "Dashboard");
    }


    private static String page(Model model, String pageName) {
        model.addAttribute("pageName", pageName);
        return "common/coming-soon";
    }
}
