package com.rootcause.fixdesk.triage;

import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStateException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The page where an admin assigns an open ticket to a technician, and the workload
 * page (Module 3). A form with errors is shown again on the same page. A ticket
 * that can no longer be assigned sends the admin to the ticket page with a message.
 */
@Controller
public class AssignmentController {

    private static final String ASSIGN_VIEW = "triage/assign";
    private static final String WORKLOAD_VIEW = "triage/workload";
    static final String FORM = "assignForm";

    private final QueueService queueService;

    public AssignmentController(QueueService queueService) {
        this.queueService = queueService;
    }

    /** Only the technician is ever bound. The ticket comes from the URL and the admin from the session. */
    @InitBinder(FORM)
    void bindTechnicianOnly(WebDataBinder binder) {
        binder.setAllowedFields("technicianId");
        // A choice that is not a number (only possible by tampering) gets the normal message.
        binder.setBindingErrorProcessor(
                new ChoiceErrorProcessor(Map.of("technicianId", AssignForm.TECHNICIAN_REQUIRED)));
    }

    @GetMapping("/triage/{id}/assign")
    public String form(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                       HttpServletRequest request, Model model, RedirectAttributes redirect) {
        AssignPage page;
        try {
            page = queueService.assignPage(me, id, request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backToTicket(id, e.getMessage(), redirect);
        }
        model.addAttribute(FORM, new AssignForm());
        return show(page, model);
    }

    @PostMapping("/triage/{id}/assign")
    public String assign(@PathVariable long id, @Valid @ModelAttribute(FORM) AssignForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        String ip = request.getRemoteAddr();
        Long technicianId = form.getTechnicianId();
        try {
            AssignPage page = queueService.assignPage(me, id, ip);
            // The posted technician must be among the choices the page offered.
            if (technicianId != null && !page.offers(technicianId)) {
                errors.rejectValue("technicianId", "technician.unknown", AssignForm.TECHNICIAN_UNKNOWN);
            }
            if (errors.hasErrors()) {
                return show(page, model);
            }
            try {
                queueService.assign(me, id, technicianId, ip);
            } catch (IllegalArgumentException e) {
                // The technician went off duty between the check above and the UPDATE.
                errors.rejectValue("technicianId", "technician.unknown", AssignForm.TECHNICIAN_UNKNOWN);
                return show(queueService.assignPage(me, id, ip), model);
            }
        } catch (TicketStateException e) {
            return backToTicket(id, e.getMessage(), redirect);
        }
        redirect.addFlashAttribute("success", "Ticket #" + id + " was assigned. It stays open until work starts.");
        return "redirect:/triage/queue";
    }

    @GetMapping("/admin/workload")
    public String workload(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("workload", queueService.workload(me));
        return WORKLOAD_VIEW;
    }

    private static String show(AssignPage page, Model model) {
        model.addAttribute("page", page);
        return ASSIGN_VIEW;
    }

    /** The ticket page shows the message; it checks access again when it loads. */
    private static String backToTicket(long id, String message, RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", message);
        return "redirect:/tickets/" + id;
    }
}
