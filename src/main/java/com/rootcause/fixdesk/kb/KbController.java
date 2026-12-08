package com.rootcause.fixdesk.kb;

import com.rootcause.fixdesk.security.SessionUser;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.SessionAttribute;

/**
 * The knowledge base for every role (Module 6): the search page and one article.
 * Both are plain GETs that change nothing a person typed. The search text goes to
 * the service as it arrived; the service trims, cuts and cleans it.
 */
@Controller
public class KbController {

    private static final String SEARCH_VIEW = "kb/search";
    private static final String ARTICLE_VIEW = "kb/article";

    private final KbService kbService;

    public KbController(KbService kbService) {
        this.kbService = kbService;
    }

    /** Without "q", or with an empty one, the page lists the most-viewed published articles. */
    @GetMapping("/kb")
    public String search(@RequestParam(name = "q", required = false) String q,
                         @SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("search", kbService.search(me, q));
        return SEARCH_VIEW;
    }

    /** A draft is the 404 page for everyone but its author and admins. */
    @GetMapping("/kb/{id}")
    public String article(@PathVariable long id, @SessionAttribute(SessionUser.ATTR) SessionUser me, Model model) {
        model.addAttribute("article", kbService.read(me, id));
        return ARTICLE_VIEW;
    }
}
