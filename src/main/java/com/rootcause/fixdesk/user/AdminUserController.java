package com.rootcause.fixdesk.user;

import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import org.springframework.core.ResolvableType;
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

/** The admin's user list, and creating, editing, deactivating and reactivating accounts (Module 1). */
@Controller
public class AdminUserController {

    private static final String LIST_VIEW = "user/admin-users";
    private static final String FORM_VIEW = "user/admin-user-form";
    private static final String BACK_TO_LIST = "redirect:/admin/users";
    private static final String NO_CHANGES = "No changes to save.";

    private final AdminUserService adminUserService;
    private final PasswordService passwordService;

    public AdminUserController(AdminUserService adminUserService, PasswordService passwordService) {
        this.adminUserService = adminUserService;
        this.passwordService = passwordService;
    }

    /**
     * Only these fields are ever bound from a user form. Whether an account is active
     * is never taken from a form (it has its own two actions), and the edit form
     * takes no password.
     */
    @InitBinder("form")
    void bindUserFormFieldsOnly(WebDataBinder binder) {
        if (isCreateForm(binder)) {
            binder.setAllowedFields("name", "email", "role", "password", "confirmPassword");
        } else {
            binder.setAllowedFields("name", "email", "role");
        }
        // Name and email are trimmed before validation. Passwords are bound exactly as typed.
        binder.registerCustomEditor(String.class, "name", new StringTrimmerEditor(false));
        binder.registerCustomEditor(String.class, "email", new StringTrimmerEditor(false));
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of("role", AdminUserEditForm.ROLE_REQUIRED)));
    }

    /**
     * The binder is set up before the form object exists, so on a POST there is only the
     * declared type to go by. Anything that is not clearly the create form gets the shorter list.
     */
    private static boolean isCreateForm(WebDataBinder binder) {
        if (binder.getTarget() != null) {
            return binder.getTarget() instanceof AdminUserCreateForm;
        }
        ResolvableType type = binder.getTargetType();
        Class<?> declared = type == null ? null : type.resolve();
        return declared != null && AdminUserCreateForm.class.isAssignableFrom(declared);
    }

    // ---- list ----

    @GetMapping("/admin/users")
    public String list(Model model) {
        model.addAttribute("users", adminUserService.list());
        return LIST_VIEW;
    }

    // ---- create ----

    @GetMapping("/admin/users/new")
    public String createForm(Model model) {
        model.addAttribute("form", new AdminUserCreateForm());
        return showCreateForm(model);
    }

    @PostMapping("/admin/users/new")
    public String create(@Valid @ModelAttribute("form") AdminUserCreateForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        if (!errors.hasFieldErrors("password")) {
            passwordService.validate(form.getPassword())
                    .ifPresent(message -> errors.rejectValue("password", "password.length", message));
        }
        if (!errors.hasFieldErrors("confirmPassword") && !form.getConfirmPassword().equals(form.getPassword())) {
            errors.rejectValue("confirmPassword", "password.mismatch", "The two passwords do not match.");
        }
        if (errors.hasErrors()) {
            return showCreateForm(model);
        }
        try {
            adminUserService.create(me, form, request.getRemoteAddr());
        } catch (EmailAlreadyUsedException e) {
            errors.rejectValue("email", "email.taken", "This email already has an account.");
            return showCreateForm(model);
        }
        redirect.addFlashAttribute("success", "The account for " + form.getName() + " was created.");
        return BACK_TO_LIST;
    }

    private static String showCreateForm(Model model) {
        model.addAttribute("roles", Role.values());
        model.addAttribute("editing", false);
        return FORM_VIEW;
    }

    // ---- edit ----

    @GetMapping("/admin/users/{id}/edit")
    public String editForm(@PathVariable long id, Model model) {
        model.addAttribute("form", adminUserService.editForm(id));
        return showEditForm(id, model);
    }

    @PostMapping("/admin/users/{id}/edit")
    public String update(@PathVariable long id, @Valid @ModelAttribute("form") AdminUserEditForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            // 404 for an account that does not exist, before its form is shown again.
            adminUserService.editForm(id);
            return showEditForm(id, model);
        }
        boolean changed;
        try {
            changed = adminUserService.update(me, id, form, request.getRemoteAddr());
        } catch (EmailAlreadyUsedException e) {
            errors.rejectValue("email", "email.taken", "This email already has an account.");
            return showEditForm(id, model);
        } catch (AdminRuleException e) {
            errors.reject("admin.rule", e.getMessage());
            return showEditForm(id, model);
        }
        // Saved as it already was: say so, not that it "was updated".
        redirect.addFlashAttribute("success",
                changed ? "The account of " + form.getName() + " was updated." : NO_CHANGES);
        return BACK_TO_LIST;
    }

    private static String showEditForm(long id, Model model) {
        model.addAttribute("roles", Role.values());
        model.addAttribute("userId", id);
        model.addAttribute("editing", true);
        return FORM_VIEW;
    }

    // ---- deactivate and reactivate (accounts are never deleted) ----

    @PostMapping("/admin/users/{id}/deactivate")
    public String deactivate(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                             HttpServletRequest request, RedirectAttributes redirect) {
        try {
            adminUserService.deactivate(me, id, request.getRemoteAddr());
            redirect.addFlashAttribute("success", "The account was deactivated.");
        } catch (AdminRuleException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return BACK_TO_LIST;
    }

    @PostMapping("/admin/users/{id}/reactivate")
    public String reactivate(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                             HttpServletRequest request, RedirectAttributes redirect) {
        adminUserService.reactivate(me, id, request.getRemoteAddr());
        redirect.addFlashAttribute("success", "The account was reactivated.");
        return BACK_TO_LIST;
    }
}
