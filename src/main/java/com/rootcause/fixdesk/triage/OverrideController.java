package com.rootcause.fixdesk.triage;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStateException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.propertyeditors.StringTrimmerEditor;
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
 * The page where an admin sets a ticket's priority by hand (Module 3). A form with
 * errors is shown again on the same page. A ticket that can no longer be changed
 * sends the admin to the ticket page with a message.
 */
@Controller
public class OverrideController {

    private static final String VIEW = "triage/override";
    static final String FORM = "overrideForm";

    private static final String NOT_SAVED = "The priority could not be saved. Check the form and try again.";

    private final QueueService queueService;

    public OverrideController(QueueService queueService) {
        this.queueService = queueService;
    }

    /**
     * Only the priority and the reason are ever bound. The ticket comes from the URL,
     * the admin from the session, and the score and the source are set by the service.
     */
    @InitBinder(FORM)
    void bindPriorityAndReasonOnly(WebDataBinder binder) {
        binder.setAllowedFields("priority", "reason");
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
    }

    @GetMapping("/triage/{id}/override")
    public String form(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                       HttpServletRequest request, Model model, RedirectAttributes redirect) {
        OverridePage page;
        try {
            page = queueService.overridePage(me, id, request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backToTicket(id, e.getMessage(), redirect);
        }
        model.addAttribute(FORM, new OverrideForm());
        return show(page, model);
    }

    @PostMapping("/triage/{id}/override")
    public String override(@PathVariable long id, @Valid @ModelAttribute(FORM) OverrideForm form,
                           BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                           HttpServletRequest request, Model model, RedirectAttributes redirect) {
        String ip = request.getRemoteAddr();
        // The form's allow-list already passed when there is no error; the service checks the value again.
        Priority priority = errors.hasFieldErrors("priority") ? null : Priority.parseOrNull(form.getPriority());
        try {
            if (errors.hasErrors()) {
                return show(queueService.overridePage(me, id, ip), model);
            }
            try {
                queueService.override(me, id, priority, form.getReason(), ip);
            } catch (IllegalArgumentException e) {
                errors.reject("override.refused", NOT_SAVED);
                return show(queueService.overridePage(me, id, ip), model);
            }
        } catch (TicketStateException e) {
            return backToTicket(id, e.getMessage(), redirect);
        }
        redirect.addFlashAttribute("success", "The priority of ticket #" + id + " is now " + priority.label() + ".");
        return "redirect:/triage/queue";
    }

    private static String show(OverridePage page, Model model) {
        model.addAttribute("page", page);
        model.addAttribute("priorities", Priority.values());
        return VIEW;
    }

    /** The ticket page shows the message; it checks access again when it loads. */
    private static String backToTicket(long id, String message, RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", message);
        return "redirect:/tickets/" + id;
    }
}
