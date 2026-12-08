package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The urgent alerts for technicians and admins (Module 5): the list and the
 * acknowledge button. Nothing but the id in the URL is taken from a request.
 * RoleGuard keeps users off /alerts and the service checks the role again.
 */
@Controller
public class AlertController {

    private static final String VIEW = "comment/alerts";

    static final String ALREADY_ACKNOWLEDGED = "This alert was already acknowledged.";

    private final EscalationService escalationService;

    public AlertController(EscalationService escalationService) {
        this.escalationService = escalationService;
    }

    @GetMapping("/alerts")
    public String list(@SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                       Model model) {
        model.addAttribute("alerts", escalationService.alerts(me, request.getRemoteAddr()));
        return VIEW;
    }

    /** {@code id} is the id of an escalations row; the whole alert of its ticket is acknowledged. */
    @PostMapping("/alerts/{id}/ack")
    public String ack(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                      HttpServletRequest request, RedirectAttributes redirect) {
        AlertAck result = escalationService.acknowledge(me, id, request.getRemoteAddr());
        redirect.addFlashAttribute("success", result.acknowledgedNow()
                ? "Alert for ticket #" + result.ticketId() + " acknowledged."
                : ALREADY_ACKNOWLEDGED);
        return "redirect:/alerts";
    }
}
