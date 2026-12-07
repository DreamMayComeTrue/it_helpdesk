package com.rootcause.fixdesk.workflow;

import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.MultilineTextEditor;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.TicketStateException;
import com.rootcause.fixdesk.ticket.TicketStatus;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The status actions on the ticket page (Module 4). Each one is a POST that ends in
 * a redirect back to the ticket page, with a success or error message, or with the
 * form and its field errors so the page can show them next to the field.
 */
@Controller
public class StatusController {

    static final String STATUS_FORM = "statusForm";
    static final String REOPEN_FORM = "reopenForm";
    static final String RATE_FORM = "rateForm";

    private static final String NOT_SAVED = "This change could not be saved. Check the form and try again.";
    private static final String NOT_CHANGED = "The status was not changed. Check the form and try again.";

    private final StatusService statusService;

    public StatusController(StatusService statusService) {
        this.statusService = statusService;
    }

    /**
     * Only the status asked for and the note are ever bound. The ticket comes from the
     * URL and the actor from the session; an assignee is never taken from a request.
     */
    @InitBinder(STATUS_FORM)
    void bindStatusAndNoteOnly(WebDataBinder binder) {
        binder.setAllowedFields("toStatus", "note");
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
        // The note is a textarea: its line breaks count as one character each, as in the browser.
        binder.registerCustomEditor(String.class, "note", new MultilineTextEditor(true));
    }

    @InitBinder(REOPEN_FORM)
    void bindReopenReasonOnly(WebDataBinder binder) {
        binder.setAllowedFields("reason");
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
        binder.registerCustomEditor(String.class, "reason", new MultilineTextEditor(true));
    }

    @InitBinder(RATE_FORM)
    void bindRatingAndCommentOnly(WebDataBinder binder) {
        binder.setAllowedFields("rating", "comment");
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
        binder.registerCustomEditor(String.class, "comment", new MultilineTextEditor(true));
        // A rating that is not a number (only possible by tampering) gets the normal message.
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of("rating", RateForm.RATING_REQUIRED)));
    }

    // ---- staff: start, resolve, close ----

    @PostMapping("/tickets/{id}/status")
    public String changeStatus(@PathVariable long id, @Valid @ModelAttribute(STATUS_FORM) StatusForm form,
                               BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                               HttpServletRequest request, RedirectAttributes redirect) {
        TicketStatus to = errors.hasFieldErrors("toStatus") ? null : TicketStatus.valueOf(form.getToStatus());
        if (to == TicketStatus.RESOLVED && !errors.hasFieldErrors("note")
                && (form.getNote() == null || form.getNote().length() < StatusForm.RESOLVE_NOTE_MIN)) {
            // The service checks the same again.
            errors.rejectValue("note", "note.required", StatusForm.NOTE_REQUIRED);
        }
        if (errors.hasErrors()) {
            if (to == TicketStatus.IN_PROGRESS) {
                // The start form has no note field, so a message next to that field would never be seen.
                redirect.addFlashAttribute("error", NOT_CHANGED);
            }
            return backWithErrors(id, STATUS_FORM, form, errors, redirect);
        }
        try {
            statusService.changeStatus(me, id, to, form.getNote(), request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backWithMessage(id, e.getMessage(), redirect);
        } catch (IllegalArgumentException e) {
            return backWithMessage(id, NOT_SAVED, redirect);
        }
        redirect.addFlashAttribute("success", "Ticket #" + id + " " + switch (to) {
            case IN_PROGRESS -> "is now in progress.";
            case RESOLVED -> "was resolved.";
            default -> "was closed.";
        });
        return toTicket(id);
    }

    // ---- the reporter: confirm, reopen, rate ----

    @PostMapping("/tickets/{id}/confirm")
    public String confirm(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                          HttpServletRequest request, RedirectAttributes redirect) {
        try {
            statusService.confirm(me, id, request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backWithMessage(id, e.getMessage(), redirect);
        }
        redirect.addFlashAttribute("success", "Ticket #" + id + " was closed. Thank you for confirming the fix.");
        return toTicket(id);
    }

    @PostMapping("/tickets/{id}/reopen")
    public String reopen(@PathVariable long id, @Valid @ModelAttribute(REOPEN_FORM) ReopenForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return backWithErrors(id, REOPEN_FORM, form, errors, redirect);
        }
        try {
            statusService.reopen(me, id, form.getReason(), request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backWithMessage(id, e.getMessage(), redirect);
        } catch (IllegalArgumentException e) {
            return backWithMessage(id, NOT_SAVED, redirect);
        }
        redirect.addFlashAttribute("success", "Ticket #" + id + " was reopened.");
        return toTicket(id);
    }

    @PostMapping("/tickets/{id}/rate")
    public String rate(@PathVariable long id, @Valid @ModelAttribute(RATE_FORM) RateForm form,
                       BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                       HttpServletRequest request, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return backWithErrors(id, RATE_FORM, form, errors, redirect);
        }
        try {
            statusService.rate(me, id, form.getRating(), form.getComment(), request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backWithMessage(id, e.getMessage(), redirect);
        } catch (IllegalArgumentException e) {
            return backWithMessage(id, NOT_SAVED, redirect);
        }
        redirect.addFlashAttribute("success", "Thank you. Your rating for ticket #" + id + " was saved.");
        return toTicket(id);
    }

    // ---- back to the ticket page ----

    /**
     * The form and its errors travel with the redirect, so the ticket page shows the
     * message next to the field. The ticket page checks access again when it loads.
     */
    private static String backWithErrors(long id, String formName, Object form, BindingResult errors,
                                         RedirectAttributes redirect) {
        redirect.addFlashAttribute(formName, form);
        redirect.addFlashAttribute(BindingResult.MODEL_KEY_PREFIX + formName, errors);
        return toTicket(id);
    }

    private static String backWithMessage(long id, String message, RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", message);
        return toTicket(id);
    }

    private static String toTicket(long id) {
        return "redirect:/tickets/" + id;
    }
}
