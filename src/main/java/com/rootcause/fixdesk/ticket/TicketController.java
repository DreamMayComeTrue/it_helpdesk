package com.rootcause.fixdesk.ticket;

import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.MultilineTextEditor;
import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.factory.ObjectProvider;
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

/** My Tickets, the ticket page, and the new, edit and cancel forms (Module 2). */
@Controller
public class TicketController {

    private static final String FORM_VIEW = "ticket/form";
    private static final String DETAIL_VIEW = "ticket/detail";

    /**
     * Shown when a dropdown or Yes/No field arrives with a value that is not a number
     * or a boolean (only possible by tampering): the field's normal message, never
     * the conversion error with its class names.
     */
    private static final Map<String, String> CHOICE_MESSAGES = Map.of(
            "categoryId", TicketEditForm.CATEGORY_REQUIRED,
            "locationId", TicketEditForm.LOCATION_REQUIRED,
            "formInDanger", TicketForm.IN_DANGER_REQUIRED,
            "formHasAlternative", TicketForm.HAS_ALTERNATIVE_REQUIRED);

    private final TicketService ticketService;
    /** The parts of the ticket page that other modules supply; empty when none is present. */
    private final ObjectProvider<TicketPagePanel> panels;

    public TicketController(TicketService ticketService, ObjectProvider<TicketPagePanel> panels) {
        this.ticketService = ticketService;
        this.panels = panels;
    }

    /**
     * Only these fields are ever bound from a ticket form. The reporter comes from
     * the session, and status and priority are never taken from a request.
     */
    @InitBinder("form")
    void bindTicketFormFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("title", "description", "categoryId", "locationId", "formInDanger",
                "formHasAlternative");
        // Trim before validation, so "   ab   " cannot pass the length rule. Nothing typed arrives as
        // null, so the page shows the "enter ..." message alone and not the length message as well.
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
        // The description is a textarea: its line breaks count as one character each, as in the browser.
        binder.registerCustomEditor(String.class, "description", new MultilineTextEditor(true));
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(CHOICE_MESSAGES));
    }

    @InitBinder("cancelForm")
    void bindCancelReasonOnly(WebDataBinder binder) {
        binder.setAllowedFields("reason");
        // An empty or all-spaces reason counts as no reason. The reason is a textarea too.
        binder.registerCustomEditor(String.class, new MultilineTextEditor(true));
    }

    // ---- read ----

    @GetMapping("/tickets/mine")
    public String mine(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("tickets", ticketService.listMine(me, null));
        return "ticket/mine";
    }

    @GetMapping("/tickets/{id}")
    public String detail(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model) {
        String ip = request.getRemoteAddr();
        model.addAttribute("ticket", ticketService.get(me, id, ip));
        model.addAttribute("cancelForm", new CancelForm());
        addPanels(me, id, ip, model);
        return DETAIL_VIEW;
    }

    /**
     * Adds what the other modules show on the ticket page. Call it only after
     * {@link TicketService#get} has allowed the viewer. Merging keeps what is already
     * in the model, so a form that came back with its errors in a redirect is not replaced.
     */
    private void addPanels(SessionUser me, long id, String ip, Model model) {
        panels.orderedStream().forEach(panel -> model.mergeAttributes(panel.attributes(me, id, ip)));
    }

    // ---- create ----

    @GetMapping("/tickets/new")
    public String newForm(Model model) {
        model.addAttribute("form", new TicketForm());
        return showNewForm(model, ticketService.newFormOptions());
    }

    @PostMapping("/tickets/new")
    public String create(@Valid @ModelAttribute("form") TicketForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        TicketFormOptions options = ticketService.newFormOptions();
        rejectChoicesThatWereNotOffered(form, options, errors);
        if (errors.hasErrors()) {
            return showNewForm(model, options);
        }
        long id;
        try {
            id = ticketService.create(me, form, request.getRemoteAddr());
        } catch (IllegalArgumentException e) {
            // A choice stopped being offered between the check above and the insert (a location was hidden).
            errors.reject("ticket.refused", "This ticket could not be saved. Check the form and submit it again.");
            return showNewForm(model, options);
        }
        redirect.addFlashAttribute("success", "Ticket #" + id + " was submitted.");
        return "redirect:/tickets/" + id;
    }

    private static String showNewForm(Model model, TicketFormOptions options) {
        model.addAttribute("options", options);
        model.addAttribute("editing", false);
        return FORM_VIEW;
    }

    // ---- edit (the reporter, while the ticket is OPEN) ----

    @GetMapping("/tickets/{id}/edit")
    public String editForm(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                           HttpServletRequest request, Model model, RedirectAttributes redirect) {
        String ip = request.getRemoteAddr();
        try {
            model.addAttribute("form", ticketService.editForm(me, id, ip));
        } catch (TicketStateException e) {
            return backToTicket(id, e, redirect);
        }
        return showEditForm(me, id, ticketService.editFormOptions(me, id, ip), ip, model);
    }

    @PostMapping("/tickets/{id}/edit")
    public String update(@PathVariable long id, @Valid @ModelAttribute("form") TicketEditForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        String ip = request.getRemoteAddr();
        // Owner check first (403 or 404), before any validation message is shown.
        TicketFormOptions options = ticketService.editFormOptions(me, id, ip);
        rejectChoicesThatWereNotOffered(form, options, errors);
        boolean changed;
        try {
            if (errors.hasErrors()) {
                // Still OPEN? If not, there is no form to show again.
                ticketService.editForm(me, id, ip);
                return showEditForm(me, id, options, ip, model);
            }
            changed = ticketService.update(me, id, form, ip);
        } catch (TicketStateException e) {
            return backToTicket(id, e, redirect);
        } catch (IllegalArgumentException e) {
            // A choice stopped being offered between the check above and the update.
            errors.reject("ticket.refused", "This ticket could not be saved. Check the form and submit it again.");
            return showEditForm(me, id, options, ip, model);
        }
        // Saved as it already was: say so, not that it "was updated".
        redirect.addFlashAttribute("success", changed ? "Ticket #" + id + " was updated." : "No changes to save.");
        return "redirect:/tickets/" + id;
    }

    private String showEditForm(SessionUser me, long id, TicketFormOptions options, String ip, Model model) {
        model.addAttribute("options", options);
        // For the two safety answers, shown read-only.
        model.addAttribute("ticket", ticketService.get(me, id, ip));
        model.addAttribute("ticketId", id);
        model.addAttribute("editing", true);
        return FORM_VIEW;
    }

    // ---- cancel (the reporter, while OPEN or IN_PROGRESS) ----

    @PostMapping("/tickets/{id}/cancel")
    public String cancel(@PathVariable long id, @Valid @ModelAttribute("cancelForm") CancelForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        String ip = request.getRemoteAddr();
        if (errors.hasErrors()) {
            model.addAttribute("ticket", ticketService.get(me, id, ip));
            addPanels(me, id, ip, model);
            return DETAIL_VIEW;
        }
        try {
            ticketService.cancel(me, id, form.getReason(), ip);
        } catch (TicketStateException e) {
            return backToTicket(id, e, redirect);
        }
        redirect.addFlashAttribute("success", "Ticket #" + id + " was cancelled.");
        return "redirect:/tickets/" + id;
    }

    /** The status no longer allows the action: back to the ticket page with the reason. */
    private static String backToTicket(long id, TicketStateException e, RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", e.getMessage());
        return "redirect:/tickets/" + id;
    }

    /** The posted ids must be among the choices the form offered; the service checks the same again. */
    private static void rejectChoicesThatWereNotOffered(TicketEditForm form, TicketFormOptions options,
                                                        BindingResult errors) {
        Long categoryId = form.getCategoryId();
        if (categoryId != null && options.categories().stream().noneMatch(c -> c.id() == categoryId)) {
            errors.rejectValue("categoryId", "category.unknown", "Choose a category from the list.");
        }
        Long locationId = form.getLocationId();
        if (locationId != null && options.locations().stream().noneMatch(l -> l.id() == locationId)) {
            errors.rejectValue("locationId", "location.unknown", "Choose a location from the list.");
        }
    }
}
