package com.rootcause.fixdesk.kb;

import java.util.List;
import java.util.Map;

import com.rootcause.fixdesk.common.ChoiceErrorProcessor;
import com.rootcause.fixdesk.common.UnicodeTrimmerEditor;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Category;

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
 * Writing articles (Module 6), for technicians and admins: the list, the form for
 * a new article, the form to edit one, and for admins publish and unpublish. A
 * form with errors is shown again on its own page. There is no route that deletes
 * an article.
 */
@Controller
public class KbManageController {

    private static final String LIST_VIEW = "kb/manage";
    private static final String FORM_VIEW = "kb/form";
    private static final String BACK_TO_LIST = "redirect:/kb/manage";

    static final String FORM = "form";

    static final String SAVED_AS_DRAFT = "Article saved as a draft.";
    static final String UPDATED = "Article updated.";
    static final String UPDATED_NOW_DRAFT = "Article updated. It is a draft until an admin publishes it.";
    static final String NOTHING_CHANGED = "Nothing was changed.";
    static final String PUBLISHED = "Article published.";
    static final String ALREADY_PUBLISHED = "This article is already published.";
    static final String UNPUBLISHED = "Article unpublished. It is a draft again.";
    static final String ALREADY_DRAFT = "This article is already a draft.";
    private static final String NOT_SAVED = "This article could not be saved. Check the form and submit it again.";

    private final KbService kbService;

    public KbManageController(KbService kbService) {
        this.kbService = kbService;
    }

    /**
     * Only these fields are ever bound from the article form. The author comes from the
     * session and the article from the URL; whether it is published and how often it was
     * viewed are never taken from a request.
     */
    @InitBinder(FORM)
    void bindArticleFormFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("title", "categoryId", "body");
        // Trim before validation; nothing typed arrives as null, so each field shows one message. So
        // does text made of spaces of any kind (no-break, ideographic, zero-width) only.
        binder.registerCustomEditor(String.class, new UnicodeTrimmerEditor(false));
        // The text is a textarea: its line breaks count as one character each, as in the browser.
        binder.registerCustomEditor(String.class, "body", new UnicodeTrimmerEditor(true));
        // A category that is not a number (only possible by tampering) gets the normal message.
        binder.setBindingErrorProcessor(new ChoiceErrorProcessor(Map.of(
                "categoryId", KbArticleForm.CATEGORY_REQUIRED)));
    }

    // ---- list ----

    @GetMapping("/kb/manage")
    public String list(@SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                       Model model) {
        model.addAttribute("articles", kbService.manageList(me, request.getRemoteAddr()));
        return LIST_VIEW;
    }

    // ---- create ----

    @GetMapping("/kb/manage/new")
    public String newForm(Model model) {
        model.addAttribute(FORM, new KbArticleForm());
        return showForm(null, model);
    }

    @PostMapping("/kb/manage/new")
    public String create(@Valid @ModelAttribute(FORM) KbArticleForm form, BindingResult errors,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model, RedirectAttributes redirect) {
        List<Category> categories = kbService.categories();
        rejectUnknownCategory(form, errors, categories);
        if (errors.hasErrors()) {
            return showForm(null, categories, model);
        }
        try {
            kbService.create(me, form, request.getRemoteAddr());
        } catch (IllegalArgumentException e) {
            // A category disappeared between the check above and the insert.
            errors.reject("article.refused", NOT_SAVED);
            return showForm(null, categories, model);
        }
        redirect.addFlashAttribute("success", SAVED_AS_DRAFT);
        return BACK_TO_LIST;
    }

    // ---- edit ----

    @GetMapping("/kb/manage/{id}/edit")
    public String editForm(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                           HttpServletRequest request, Model model) {
        model.addAttribute(FORM, kbService.editForm(me, id, request.getRemoteAddr()));
        return showForm(id, model);
    }

    @PostMapping("/kb/manage/{id}/edit")
    public String update(@PathVariable long id, @Valid @ModelAttribute(FORM) KbArticleForm form,
                         BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                         HttpServletRequest request, Model model, RedirectAttributes redirect) {
        List<Category> categories = kbService.categories();
        rejectUnknownCategory(form, errors, categories);
        if (errors.hasErrors()) {
            // 404 for an article that does not exist and for a technician's attempt at somebody else's
            // (audited), before its form is shown again.
            kbService.editForm(me, id, request.getRemoteAddr());
            return showForm(id, categories, model);
        }
        boolean changed;
        try {
            changed = kbService.update(me, id, form, request.getRemoteAddr());
        } catch (IllegalArgumentException e) {
            errors.reject("article.refused", NOT_SAVED);
            return showForm(id, categories, model);
        }
        if (!changed) {
            redirect.addFlashAttribute("success", NOTHING_CHANGED);
        } else {
            // What a technician changed waits for an admin; an admin's edit leaves the article as it was.
            redirect.addFlashAttribute("success", me.isAdmin() ? UPDATED : UPDATED_NOW_DRAFT);
        }
        return BACK_TO_LIST;
    }

    // ---- publish and unpublish (admins; RoleGuard and the service both check) ----

    @PostMapping("/kb/manage/{id}/publish")
    public String publish(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                          HttpServletRequest request, RedirectAttributes redirect) {
        boolean changed = kbService.setPublished(me, id, true, request.getRemoteAddr());
        redirect.addFlashAttribute("success", changed ? PUBLISHED : ALREADY_PUBLISHED);
        return BACK_TO_LIST;
    }

    @PostMapping("/kb/manage/{id}/unpublish")
    public String unpublish(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                            HttpServletRequest request, RedirectAttributes redirect) {
        boolean changed = kbService.setPublished(me, id, false, request.getRemoteAddr());
        redirect.addFlashAttribute("success", changed ? UNPUBLISHED : ALREADY_DRAFT);
        return BACK_TO_LIST;
    }

    // ---- the form page ----

    /** The posted category must be one of the choices the form offers; the service checks the same again. */
    private static void rejectUnknownCategory(KbArticleForm form, BindingResult errors, List<Category> categories) {
        Long categoryId = form.getCategoryId();
        if (categoryId != null && categories.stream().noneMatch(category -> category.id() == categoryId)) {
            errors.rejectValue("categoryId", "category.unknown", KbArticleForm.CATEGORY_REQUIRED);
        }
    }

    private String showForm(Long articleId, Model model) {
        return showForm(articleId, kbService.categories(), model);
    }

    /** @param articleId the article being edited, or null for a new one */
    private static String showForm(Long articleId, List<Category> categories, Model model) {
        model.addAttribute("categories", categories);
        model.addAttribute("editing", articleId != null);
        model.addAttribute("articleId", articleId);
        return FORM_VIEW;
    }
}
