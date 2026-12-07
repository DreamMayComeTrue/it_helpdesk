package com.rootcause.fixdesk.user;

import com.rootcause.fixdesk.security.CsrfTokens;
import com.rootcause.fixdesk.security.PasswordService;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.security.VoicePinPolicy;
import com.rootcause.fixdesk.user.ProfileService.PasswordChangeResult;
import com.rootcause.fixdesk.user.ProfileService.VoicePinResult;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The logged-in user's own profile, password and (for staff) voice PIN (Module 1).
 * There is no user id in any URL here: the account is always the one in the session.
 */
@Controller
public class ProfileController {

    private static final String VIEW = "user/profile";
    private static final String BACK_TO_PROFILE = "redirect:/profile";
    private static final String WRONG_PASSWORD = "Current password is incorrect.";
    private static final String LOCKED = "Too many attempts. Try again later.";

    private final ProfileService profileService;
    private final PasswordService passwordService;
    private final VoicePinPolicy voicePinPolicy;

    public ProfileController(ProfileService profileService, PasswordService passwordService,
                             VoicePinPolicy voicePinPolicy) {
        this.profileService = profileService;
        this.passwordService = passwordService;
        this.voicePinPolicy = voicePinPolicy;
    }

    /** Passwords are bound as typed: no trimming, and no other field is accepted. */
    @InitBinder("passwordForm")
    void bindPasswordFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("currentPassword", "newPassword", "confirmPassword");
    }

    @InitBinder("pinForm")
    void bindPinFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("currentPassword", "pin", "confirmPin");
    }

    @GetMapping("/profile")
    public String show(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        return showProfile(me, model);
    }

    // ---- password ----

    @PostMapping("/profile/password")
    public String changePassword(@Valid @ModelAttribute("passwordForm") PasswordChangeForm form,
                                 BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                                 HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (!errors.hasFieldErrors("newPassword")) {
            passwordService.validate(form.getNewPassword())
                    .ifPresent(message -> errors.rejectValue("newPassword", "password.length", message));
        }
        if (!errors.hasFieldErrors("confirmPassword") && !form.getConfirmPassword().equals(form.getNewPassword())) {
            errors.rejectValue("confirmPassword", "password.mismatch", "The two passwords do not match.");
        }
        if (errors.hasErrors()) {
            return showProfile(me, model);
        }

        PasswordChangeResult result = profileService.changePassword(me, form.getCurrentPassword(),
                form.getNewPassword(), request.getRemoteAddr());
        switch (result) {
            case WRONG_CURRENT -> errors.rejectValue("currentPassword", "password.wrong", WRONG_PASSWORD);
            case LOCKED -> errors.reject("password.locked", LOCKED);
            case SAME_AS_OLD -> errors.rejectValue("newPassword", "password.same",
                    "Choose a password different from the current one.");
            case CHANGED -> {
                // A new session id and CSRF token: whatever was known about the old session stops working.
                request.changeSessionId();
                CsrfTokens.rotate(request.getSession());
                redirect.addFlashAttribute("success", "Your password was changed.");
                return BACK_TO_PROFILE;
            }
        }
        return showProfile(me, model);
    }

    // ---- voice PIN (staff; RoleGuard keeps users off /profile/pin/**, and the service checks again) ----

    @PostMapping("/profile/pin")
    public String setPin(@Valid @ModelAttribute("pinForm") VoicePinForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        if (!errors.hasFieldErrors("pin")) {
            voicePinPolicy.validate(form.getPin())
                    .ifPresent(message -> errors.rejectValue("pin", "pin.rule", message));
        }
        if (!errors.hasFieldErrors("confirmPin") && !form.getConfirmPin().equals(form.getPin())) {
            errors.rejectValue("confirmPin", "pin.mismatch", "The two PINs do not match.");
        }
        if (errors.hasErrors()) {
            return showProfile(me, model);
        }

        VoicePinResult result = profileService.setVoicePin(me, form.getCurrentPassword(), form.getPin(),
                request.getRemoteAddr());
        switch (result) {
            case WRONG_PASSWORD -> errors.rejectValue("currentPassword", "password.wrong", WRONG_PASSWORD);
            case LOCKED -> errors.reject("password.locked", LOCKED);
            case SET -> {
                redirect.addFlashAttribute("success", "Your voice PIN was set.");
                return BACK_TO_PROFILE;
            }
        }
        return showProfile(me, model);
    }

    @PostMapping("/profile/pin/clear")
    public String clearPin(@SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                           RedirectAttributes redirect) {
        profileService.clearVoicePin(me, request.getRemoteAddr());
        redirect.addFlashAttribute("success", "Your voice PIN was removed.");
        return BACK_TO_PROFILE;
    }

    /** The page holds both forms; the one that was not posted is shown empty. */
    private String showProfile(SessionUser me, Model model) {
        if (!model.containsAttribute("passwordForm")) {
            model.addAttribute("passwordForm", new PasswordChangeForm());
        }
        if (!model.containsAttribute("pinForm")) {
            model.addAttribute("pinForm", new VoicePinForm());
        }
        model.addAttribute("profile", profileService.view(me));
        model.addAttribute("pinLengthRule", voicePinPolicy.lengthRule());
        return VIEW;
    }
}
