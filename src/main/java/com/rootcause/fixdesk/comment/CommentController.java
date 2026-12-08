package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.common.UnicodeTrimmerEditor;
import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.stereotype.Controller;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Adding a comment on the ticket page (Module 5). The POST always ends in a
 * redirect back to the ticket page: with a success or error message, or with the
 * form and its field errors so the page can show them next to the field.
 */
@Controller
public class CommentController {

    static final String COMMENT_FORM = "commentForm";

    static final String POSTED = "Your comment was posted.";
    private static final String NOT_SAVED = "Your comment could not be saved. Check the form and try again.";

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    /** Only the text is ever bound. The ticket comes from the URL and the author from the session. */
    @InitBinder(COMMENT_FORM)
    void bindBodyOnly(WebDataBinder binder) {
        binder.setAllowedFields("body");
        // A textarea: its line breaks count as one character each, as in the browser. Nothing typed is
        // null, and so is text made of spaces of any kind (no-break, ideographic, zero-width) only.
        binder.registerCustomEditor(String.class, new UnicodeTrimmerEditor(true));
    }

    @PostMapping("/tickets/{id}/comments")
    public String add(@PathVariable long id, @Valid @ModelAttribute(COMMENT_FORM) CommentForm form,
                      BindingResult errors, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                      HttpServletRequest request, RedirectAttributes redirect) {
        String ip = request.getRemoteAddr();
        try {
            if (errors.hasErrors()) {
                // Who may comment is decided before anything is said about the text: a stranger gets the
                // audited 403 page whatever they typed, and never a field message.
                commentService.requireMayComment(me, id, ip);
                // The form and its errors travel with the redirect, and wait in the session until the
                // ticket page is shown. A text of any length can be posted: no more than a comment may
                // hold is kept, so the person gets the start of the text back with the message.
                form.setBody(cut(form.getBody()));
                redirect.addFlashAttribute(COMMENT_FORM, form);
                redirect.addFlashAttribute(BindingResult.MODEL_KEY_PREFIX + COMMENT_FORM, withCutText(form, errors));
                return toTicket(id);
            }
            commentService.add(me, id, form.getBody(), ip);
        } catch (CommentRefusedException e) {
            // One of the two fixed sentences of that exception.
            redirect.addFlashAttribute("error", e.getMessage());
            return toTicket(id);
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", NOT_SAVED);
            return toTicket(id);
        }
        redirect.addFlashAttribute("success", POSTED);
        return toTicket(id);
    }

    /**
     * The text, or its first {@link CommentForm#BODY_MAX} characters when it is longer. A character
     * outside the basic plane is two chars of a String and is never cut in two: the text is then one
     * char shorter.
     */
    static String cut(String text) {
        if (text == null || text.length() <= CommentForm.BODY_MAX) {
            return text;
        }
        int end = CommentForm.BODY_MAX;
        if (Character.isHighSurrogate(text.charAt(end - 1)) && Character.isLowSurrogate(text.charAt(end))) {
            end--;
        }
        return text.substring(0, end);
    }

    /**
     * The same errors, for the redirect. Each error of the binder remembers the text it refused,
     * whole, and the ticket page writes that text back into the field: cutting the form alone
     * would leave the long text in the session. The copies remember the cut text and belong to
     * the form that travels; codes, arguments and messages are the ones validation gave.
     */
    private static BindingResult withCutText(CommentForm form, BindingResult errors) {
        BindingResult kept = new BeanPropertyBindingResult(form, COMMENT_FORM);
        for (ObjectError error : errors.getAllErrors()) {
            if (error instanceof FieldError field) {
                Object refused = field.getRejectedValue() instanceof String text ? cut(text) : field.getRejectedValue();
                kept.addError(new FieldError(COMMENT_FORM, field.getField(), refused, field.isBindingFailure(),
                        field.getCodes(), field.getArguments(), field.getDefaultMessage()));
            } else {
                kept.addError(new ObjectError(COMMENT_FORM, error.getCodes(), error.getArguments(),
                        error.getDefaultMessage()));
            }
        }
        return kept;
    }

    private static String toTicket(long id) {
        return "redirect:/tickets/" + id;
    }
}
