package com.rootcause.fixdesk.workflow;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.MultilineTextEditor;
import com.rootcause.fixdesk.common.NotFoundException;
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
 * The incident pages for staff (Module 4): the list with its suggestions, the form
 * for a new incident, and the incident page where tickets are linked, detached and
 * resolved together. A form with errors is shown again on its own page.
 */
@Controller
public class IncidentController {

    private static final String LIST_VIEW = "workflow/incidents";
    private static final String FORM_VIEW = "workflow/incident-form";
    private static final String DETAIL_VIEW = "workflow/incident-detail";

    static final String FORM = "form";
    static final String LINK_FORM = "linkForm";
    static final String DETACH_FORM = "detachForm";
    static final String RESOLVE_FORM = "resolveForm";

    private static final String NOT_SAVED = "This incident could not be saved. Check the form and submit it again.";
    private static final String ALREADY_RESOLVED = "This incident is already resolved.";

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    /**
     * Only these fields are ever bound from the incident form. Who created the incident
     * comes from the session, and its status is never taken from a request.
     */
    @InitBinder(FORM)
    void bindIncidentFormFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("title", "locationId", "ticketIds");
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
        // A choice that is not a number (only possible by tampering) gets the normal message.
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of(
                "locationId", IncidentForm.LOCATION_UNKNOWN,
                "ticketIds", IncidentForm.TICKETS_UNKNOWN)));
    }

    @InitBinder(LINK_FORM)
    void bindTicketToLinkOnly(WebDataBinder binder) {
        binder.setAllowedFields("ticketId");
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of("ticketId", LinkForm.TICKET_REQUIRED)));
    }

    @InitBinder(DETACH_FORM)
    void bindTicketToDetachOnly(WebDataBinder binder) {
        binder.setAllowedFields("ticketId");
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of("ticketId", DetachForm.TICKET_REQUIRED)));
    }

    @InitBinder(RESOLVE_FORM)
    void bindResolutionNoteOnly(WebDataBinder binder) {
        binder.setAllowedFields("resolutionNote");
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
        // The note is a textarea: its line breaks count as one character each, as in the browser.
        binder.registerCustomEditor(String.class, "resolutionNote", new MultilineTextEditor(true));
    }

    // ---- list ----

    @GetMapping("/incidents")
    public String list(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("incidents", incidentService.list(me));
        model.addAttribute("suggestions", incidentService.suggestions(me));
        return LIST_VIEW;
    }

    // ---- create ----

    /**
     * The empty form, or the form filled in from a suggestion on the list page: a title,
     * a location and the tickets to link. Nothing is saved here; the title can still be
     * changed before the form is submitted.
     */
    @GetMapping("/incidents/new")
    public String newForm(@ModelAttribute(FORM) IncidentForm form, BindingResult errors,
                          @SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        IncidentFormOptions options = incidentService.formOptions(me);
        // What a link carried in is only a proposal: anything that is not offered here is dropped.
        Long locationId = form.getLocationId();
        if (locationId != null && options.locations().stream().noneMatch(l -> l.id() == locationId)) {
            form.setLocationId(null);
        }
        form.setTicketIds(selected(form, options).stream().map(LinkCandidate::id).toList());
        return showForm(form, options, model);
    }

    @PostMapping("/incidents/new")
    public String create(@Valid @ModelAttribute(FORM) IncidentForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        IncidentFormOptions options = incidentService.formOptions(me);
        // The posted location must be among the choices the form offered; the service checks the same again.
        Long locationId = form.getLocationId();
        if (locationId != null && options.locations().stream().noneMatch(l -> l.id() == locationId)) {
            errors.rejectValue("locationId", "location.unknown", IncidentForm.LOCATION_UNKNOWN);
        }
        if (errors.hasErrors()) {
            return showForm(form, options, model);
        }
        long id;
        try {
            id = incidentService.create(me, form.getTitle(), locationId, form.getTicketIds(),
                    request.getRemoteAddr());
        } catch (IllegalArgumentException e) {
            // A location was hidden between the check above and the insert.
            errors.reject("incident.refused", NOT_SAVED);
            return showForm(form, options, model);
        }
        long asked = form.getTicketIds().stream().filter(Objects::nonNull).distinct().count();
        long linked = incidentService.detail(me, id).tickets().size();
        redirect.addFlashAttribute("success", createdMessage(id, linked, asked - linked));
        return toIncident(id);
    }

    private static String showForm(IncidentForm form, IncidentFormOptions options, Model model) {
        model.addAttribute("options", options);
        // For the read-only list of the tickets that will be linked.
        model.addAttribute("selectedTickets", selected(form, options));
        return FORM_VIEW;
    }

    /** The tickets named in the form that this person may link, in the order they are offered. */
    private static List<LinkCandidate> selected(IncidentForm form, IncidentFormOptions options) {
        List<Long> ids = form.getTicketIds();
        return options.candidates().stream().filter(candidate -> ids.contains(candidate.id())).toList();
    }

    private static String createdMessage(long id, long linked, long leftOut) {
        StringBuilder message = new StringBuilder("Incident #" + id + " was created");
        if (linked > 0) {
            message.append(" with ").append(count(linked, "linked ticket", "linked tickets"));
        }
        message.append('.');
        if (leftOut > 0) {
            // A count only: nothing about tickets this person may not see.
            message.append(' ').append(count(leftOut, "ticket", "tickets")).append(" could not be linked.");
        }
        return message.toString();
    }

    // ---- one incident ----

    @GetMapping("/incidents/{id}")
    public String detail(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        return showDetail(incidentService.detail(me, id), model);
    }

    @PostMapping("/incidents/{id}/link")
    public String link(@PathVariable long id, @Valid @ModelAttribute(LINK_FORM) LinkForm form,
                       BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                       HttpServletRequest request, Model model, RedirectAttributes redirect) {
        // 404 for an incident that does not exist, before anything else.
        IncidentDetail detail = incidentService.detail(me, id);
        if (!detail.incident().open()) {
            return backWithError(id, ALREADY_RESOLVED, redirect);
        }
        if (errors.hasErrors()) {
            return showDetail(detail, model);
        }
        long ticketId = form.getTicketId();
        // The posted ticket should be among the choices the page offered. One that is not still goes
        // to the service, which checks its own rules and records a ticket this person may not work on.
        boolean offered = detail.candidates().stream().anyMatch(c -> c.id() == ticketId);
        try {
            incidentService.link(me, id, ticketId, request.getRemoteAddr());
        } catch (TicketStateException e) {
            if (!offered) {
                return notOffered(errors, detail, model);
            }
            return backWithError(id, e.getMessage(), redirect);
        } catch (ForbiddenException | NotFoundException e) {
            if (offered) {
                throw e;
            }
            // The same answer whether the ticket is somebody else's or does not exist at all.
            return notOffered(errors, detail, model);
        }
        redirect.addFlashAttribute("success", "Ticket #" + ticketId + " was linked to this incident.");
        return toIncident(id);
    }

    private static String notOffered(BindingResult errors, IncidentDetail detail, Model model) {
        errors.rejectValue("ticketId", "ticket.unknown", LinkForm.TICKET_UNKNOWN);
        return showDetail(detail, model);
    }

    @PostMapping("/incidents/{id}/detach")
    public String detach(@PathVariable long id, @Valid @ModelAttribute(DETACH_FORM) DetachForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return showDetail(incidentService.detail(me, id), model);
        }
        try {
            incidentService.detach(me, id, form.getTicketId(), request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backWithError(id, e.getMessage(), redirect);
        }
        redirect.addFlashAttribute("success",
                "Ticket #" + form.getTicketId() + " was detached. It continues as a normal ticket.");
        return toIncident(id);
    }

    @PostMapping("/incidents/{id}/resolve")
    public String resolveAll(@PathVariable long id, @Valid @ModelAttribute(RESOLVE_FORM) ResolveIncidentForm form,
                             BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                             HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            IncidentDetail detail = incidentService.detail(me, id);
            // A resolved incident has no form to show the message in.
            return detail.incident().open() ? showDetail(detail, model) : backWithError(id, ALREADY_RESOLVED, redirect);
        }
        IncidentResolveResult result;
        try {
            result = incidentService.resolveAll(me, id, form.getResolutionNote(), request.getRemoteAddr());
        } catch (TicketStateException e) {
            return backWithError(id, e.getMessage(), redirect);
        } catch (IllegalArgumentException e) {
            return backWithError(id, "The tickets could not be resolved. Check the note and try again.", redirect);
        }
        redirect.addFlashAttribute("success", resolvedMessage(result));
        return toIncident(id);
    }

    /** The incident page with an empty form for each action, unless one is in the model with its errors. */
    private static String showDetail(IncidentDetail detail, Model model) {
        model.addAttribute("detail", detail);
        if (!model.containsAttribute(LINK_FORM)) {
            model.addAttribute(LINK_FORM, new LinkForm());
        }
        if (!model.containsAttribute(DETACH_FORM)) {
            model.addAttribute(DETACH_FORM, new DetachForm());
        }
        if (!model.containsAttribute(RESOLVE_FORM)) {
            model.addAttribute(RESOLVE_FORM, new ResolveIncidentForm());
        }
        return DETAIL_VIEW;
    }

    private static String resolvedMessage(IncidentResolveResult result) {
        StringBuilder message = new StringBuilder();
        message.append(count(result.resolved(), "ticket was", "tickets were")).append(" resolved.");
        if (result.skipped() > 0) {
            message.append(' ').append(count(result.skipped(), "ticket was", "tickets were"))
                    .append(" skipped because ").append(result.skipped() == 1 ? "it is" : "they are")
                    .append(" not yours to work on.");
        }
        // What the database did with the incident, not what the counts suggest.
        if (result.incidentResolved()) {
            message.append(" The incident is resolved.");
        } else if (result.skipped() > 0) {
            message.append(" The incident stays open.");
        } else {
            message.append(" The incident stays open because a linked ticket is still open or in progress.");
        }
        return message.toString();
    }

    private static String count(long number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    private static String backWithError(long id, String message, RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", message);
        return toIncident(id);
    }

    private static String toIncident(long id) {
        return "redirect:/incidents/" + id;
    }
}
