package com.rootcause.fixdesk.ticket;

import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.security.SessionUser;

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

/** The admin's locations: list, create and edit, with the critical and hidden flags (Module 2). */
@Controller
public class LocationAdminController {

    private static final String LIST_VIEW = "ticket/locations";
    private static final String FORM_VIEW = "ticket/location-form";
    private static final String BACK_TO_LIST = "redirect:/admin/locations";
    private static final String DUPLICATE = "This building already has a location with this name.";

    private final LocationService locationService;

    public LocationAdminController(LocationService locationService) {
        this.locationService = locationService;
    }

    /** Only these fields are ever bound from a location form; the id comes from the URL. */
    @InitBinder("form")
    void bindLocationFormFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("name", "building", "critical", "criticalNote", "hidden");
        // Trim before validation, so a name or note of spaces counts as empty.
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(false));
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of(
                "critical", LocationForm.CRITICAL_CHOICE,
                "hidden", LocationForm.HIDDEN_CHOICE)));
    }

    @GetMapping("/admin/locations")
    public String list(Model model) {
        model.addAttribute("locations", locationService.listAll());
        return LIST_VIEW;
    }

    // ---- create ----

    @GetMapping("/admin/locations/new")
    public String createForm(Model model) {
        model.addAttribute("form", new LocationForm());
        model.addAttribute("editing", false);
        return FORM_VIEW;
    }

    @PostMapping("/admin/locations/new")
    public String create(@Valid @ModelAttribute("form") LocationForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        if (!errors.hasErrors()) {
            try {
                locationService.create(me, form, request.getRemoteAddr());
            } catch (DuplicateLocationException e) {
                errors.rejectValue("name", "location.duplicate", DUPLICATE);
            }
        }
        if (errors.hasErrors()) {
            model.addAttribute("editing", false);
            return FORM_VIEW;
        }
        redirect.addFlashAttribute("success", "Location " + label(form) + " was created.");
        return BACK_TO_LIST;
    }

    // ---- edit ----

    @GetMapping("/admin/locations/{id}/edit")
    public String editForm(@PathVariable long id, Model model) {
        model.addAttribute("form", locationService.formFor(id));
        return showEditForm(id, model);
    }

    @PostMapping("/admin/locations/{id}/edit")
    public String update(@PathVariable long id, @Valid @ModelAttribute("form") LocationForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            // 404 for a location that does not exist, before its form is shown again.
            locationService.formFor(id);
            return showEditForm(id, model);
        }
        try {
            locationService.update(me, id, form, request.getRemoteAddr());
        } catch (DuplicateLocationException e) {
            errors.rejectValue("name", "location.duplicate", DUPLICATE);
            return showEditForm(id, model);
        }
        redirect.addFlashAttribute("success", "Location " + label(form) + " was updated.");
        return BACK_TO_LIST;
    }

    private static String showEditForm(long id, Model model) {
        model.addAttribute("locationId", id);
        model.addAttribute("editing", true);
        return FORM_VIEW;
    }

    private static String label(LocationForm form) {
        return form.getBuilding() + " - " + form.getName();
    }
}
