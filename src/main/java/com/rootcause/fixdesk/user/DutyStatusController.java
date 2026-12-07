package com.rootcause.fixdesk.user;

import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.security.SessionUser;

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

/** The duty status page: staff set their own status, an admin can set anyone's (Module 1). */
@Controller
public class DutyStatusController {

    private static final String VIEW = "user/duty";
    private static final String BACK_TO_PAGE = "redirect:/duty";

    private final DutyService dutyService;

    public DutyStatusController(DutyService dutyService) {
        this.dutyService = dutyService;
    }

    /** The status is the only field. A value outside the four known ones is the normal "choose one" error. */
    @InitBinder({"dutyForm", "rowForm"})
    void bindStatusOnly(WebDataBinder binder) {
        binder.setAllowedFields("status");
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of("status", DutyForm.STATUS_REQUIRED)));
    }

    @GetMapping("/duty")
    public String page(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        StaffDuty own = dutyService.own(me);
        DutyForm form = new DutyForm();
        form.setStatus(currentChoice(own));
        model.addAttribute("dutyForm", form);
        return showPage(me, own, model);
    }

    @PostMapping("/duty")
    public String setOwn(@Valid @ModelAttribute("dutyForm") DutyForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return showPage(me, dutyService.own(me), model);
        }
        dutyService.setOwn(me, form.getStatus(), request.getRemoteAddr());
        redirect.addFlashAttribute("success", "Your duty status is now " + form.getStatus().label() + ".");
        return BACK_TO_PAGE;
    }

    /** One row of the admin's table. Its only input is a dropdown, so an error goes back as a flash message. */
    @PostMapping("/duty/{userId}")
    public String setFor(@PathVariable long userId, @Valid @ModelAttribute("rowForm") DutyForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            redirect.addFlashAttribute("error", DutyForm.STATUS_REQUIRED);
            return BACK_TO_PAGE;
        }
        dutyService.setFor(me, userId, form.getStatus(), request.getRemoteAddr());
        redirect.addFlashAttribute("success", "The duty status was set to " + form.getStatus().label() + ".");
        return BACK_TO_PAGE;
    }

    private String showPage(SessionUser me, StaffDuty own, Model model) {
        model.addAttribute("own", own);
        model.addAttribute("statuses", DutyStatus.values());
        if (me.isAdmin()) {
            model.addAttribute("staff", dutyService.allActiveStaff(me));
        }
        return VIEW;
    }

    /** The stored status as the pre-selected choice; nothing selected if the stored value is unknown. */
    private static DutyStatus currentChoice(StaffDuty own) {
        for (DutyStatus known : DutyStatus.values()) {
            if (known.name().equals(own.dutyStatus())) {
                return known;
            }
        }
        return null;
    }
}
