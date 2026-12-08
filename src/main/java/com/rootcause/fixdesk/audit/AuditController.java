package com.rootcause.fixdesk.audit;

import com.rootcause.fixdesk.common.UnicodeTrimmerEditor;
import com.rootcause.fixdesk.security.SessionUser;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.SessionAttribute;

/**
 * The audit pages (Module 8), for admins: the search over the whole log and the
 * audit history of one ticket. Both are plain GETs that change nothing. The
 * filters go to the service as they arrived; the service checks every one.
 */
@Controller
public class AuditController {

    private static final String SEARCH_VIEW = "audit/search";
    private static final String TICKET_VIEW = "audit/ticket";

    static final String FILTER = "filter";

    private final AuditQueryService auditQueryService;

    public AuditController(AuditQueryService auditQueryService) {
        this.auditQueryService = auditQueryService;
    }

    /** Only these nine filters are ever bound from a request, each as text. */
    @InitBinder(FILTER)
    void bindFilterFieldsOnly(WebDataBinder binder) {
        binder.setAllowedFields("actor", "action", "entityType", "entityId", "from", "to", "page", "size",
                "security");
        // A filter left empty, or made of spaces of any kind only, arrives as null: no filter.
        binder.registerCustomEditor(String.class, new UnicodeTrimmerEditor(false));
    }

    @GetMapping("/audit")
    public String search(@ModelAttribute(FILTER) AuditSearchForm form,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, HttpServletRequest request,
                         Model model) {
        model.addAttribute("view", auditQueryService.search(me, form, request.getRemoteAddr()));
        return SEARCH_VIEW;
    }

    /** An unknown ticket is the 404 page. */
    @GetMapping("/audit/tickets/{id}")
    public String ticketHistory(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me,
                                HttpServletRequest request, Model model) {
        model.addAttribute("view", auditQueryService.ticketHistory(me, id, request.getRemoteAddr()));
        return TICKET_VIEW;
    }
}
