package com.rootcause.fixdesk.comment;

import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.SessionAttribute;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * A person's own notifications (Module 5), for every role. Nothing but the id in
 * the URL is taken from a request, and the service limits every read and every
 * change to the rows of the session user.
 */
@Controller
public class NotificationController {

    private static final String VIEW = "comment/notifications";

    static final String ALL_READ = "All notifications marked as read.";

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping("/notifications")
    public String list(@SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("notifications", notificationService.listMine(me));
        return VIEW;
    }

    /** Somebody else's id, or an unknown one, ends in the 404 page. */
    @PostMapping("/notifications/{id}/read")
    public String read(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                       HttpServletRequest request) {
        notificationService.markRead(me, id, request.getRemoteAddr());
        return "redirect:/notifications";
    }

    @PostMapping("/notifications/read-all")
    public String readAll(@SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                          RedirectAttributes redirect) {
        notificationService.markAllRead(me, request.getRemoteAddr());
        redirect.addFlashAttribute("success", ALL_READ);
        return "redirect:/notifications";
    }
}
