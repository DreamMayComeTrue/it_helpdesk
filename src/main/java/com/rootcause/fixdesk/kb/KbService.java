package com.rootcause.fixdesk.kb;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Category;

/**
 * The knowledge base (Module 6). Everybody searches and reads published articles.
 * Technicians and admins write them, a technician edits only their own, and only
 * an admin publishes or unpublishes. Nothing is ever deleted. Article text never
 * goes into the audit log.
 */
public interface KbService {

    /**
     * Published articles only, for every role. Nothing typed gives the most-viewed
     * articles; otherwise at most two queries, each with a limit.
     *
     * @param rawQuery the "q" request parameter as it arrived; may be null
     */
    KbSearchView search(SessionUser viewer, String rawQuery);

    /**
     * A published article, with one more view counted. A draft is shown to its author
     * (while staff) and to admins, without counting a view.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException for an unknown article and for a draft
     *         the viewer may not see: the two look the same
     */
    KbArticle read(SessionUser viewer, long id);

    /**
     * An admin gets every article, a technician their own.
     *
     * @param ip the address the request came from, for the audit row of a refusal
     * @throws com.rootcause.fixdesk.common.ForbiddenException for a user (audited KB_ACCESS_DENIED "list")
     */
    List<KbManageRow> manageList(SessionUser actor, String ip);

    /** The categories an article can be filed under, by name. */
    List<Category> categories();

    /**
     * The form filled in with the stored article.
     *
     * @throws com.rootcause.fixdesk.common.NotFoundException  for an unknown article, and for a technician
     *         who is not its author (audited KB_ACCESS_DENIED "edit"): the two look the same, so the
     *         answer does not tell a technician which article ids exist
     * @throws com.rootcause.fixdesk.common.ForbiddenException for a user (audited KB_ACCESS_DENIED "edit")
     */
    KbArticleForm editForm(SessionUser actor, long id, String ip);

    /**
     * Saves a new article as a draft written by the actor.
     *
     * @return the new article's id
     * @throws com.rootcause.fixdesk.common.ForbiddenException for a user (audited)
     * @throws IllegalArgumentException when the title or the text is missing, too short or too long, or the
     *         category does not exist
     */
    long create(SessionUser actor, KbArticleForm form, String ip);

    /**
     * Saves an edit. An admin's edit leaves the article published or draft as it was. A
     * technician's edit of their own published article returns it to draft.
     *
     * @return false when nothing was changed, so nothing was written
     * @throws com.rootcause.fixdesk.common.NotFoundException  for an unknown article, and for a technician
     *         who is not its author (audited KB_ACCESS_DENIED "edit"): the two look the same
     * @throws com.rootcause.fixdesk.common.ForbiddenException for a user (audited KB_ACCESS_DENIED "edit")
     * @throws IllegalArgumentException as for {@link #create}
     */
    boolean update(SessionUser actor, long id, KbArticleForm form, String ip);

    /**
     * Publishes or unpublishes an article. Admins only.
     *
     * @return false when the article was already in that state
     * @throws com.rootcause.fixdesk.common.ForbiddenException for anyone but an admin (audited KB_ACCESS_DENIED)
     * @throws com.rootcause.fixdesk.common.NotFoundException  for an unknown article
     */
    boolean setPublished(SessionUser actor, long id, boolean published, String ip);
}
