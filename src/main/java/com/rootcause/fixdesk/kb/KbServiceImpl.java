package com.rootcause.fixdesk.kb;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.UnicodeText;
import com.rootcause.fixdesk.security.SessionUser;
import com.rootcause.fixdesk.ticket.Category;
import com.rootcause.fixdesk.ticket.CategoryDao;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * RoleGuard keeps users off /kb/manage and technicians off publish and unpublish;
 * every rule is checked here again, and ownership is checked only here (and once
 * more in the technician's UPDATE). A technician who asks for somebody else's
 * article gets the answer of an article that does not exist. Titles and article
 * text never reach the audit log: its detail holds ids, field names and fixed codes.
 */
@Service
public class KbServiceImpl implements KbService {

    private static final String ENTITY = "KB_ARTICLE";

    /** How many articles one search or the most-viewed list returns. */
    static final int SEARCH_LIMIT = 20;
    /** How many rows the manage list reads. */
    static final int MANAGE_LIMIT = 200;

    /** Audit detail of a refused attempt. Fixed codes, never text. */
    static final String DENIED_LIST = "list";
    static final String DENIED_CREATE = "create";
    static final String DENIED_EDIT = "edit";
    static final String DENIED_PUBLISH = "publish";

    private final KbDao kbDao;
    private final CategoryDao categoryDao;
    private final AuditService auditService;
    private final Clock clock;

    public KbServiceImpl(KbDao kbDao, CategoryDao categoryDao, AuditService auditService, Clock clock) {
        this.kbDao = kbDao;
        this.categoryDao = categoryDao;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** What is stored: trimmed text with plain line breaks, within the limits, in a category that exists. */
    private record Values(String title, String body, long categoryId) {
    }

    // ---- searching and reading ----

    @Override
    public KbSearchView search(SessionUser viewer, String rawQuery) {
        requireLoggedIn(viewer);
        KbQuery query = KbQuery.of(rawQuery);
        if (query.empty()) {
            return new KbSearchView("", kbDao.latest(SEARCH_LIMIT), false);
        }
        List<KbSearchResult> results = List.of();
        if (query.fulltextUsable()) {
            results = kbDao.search(query.fulltext(), SEARCH_LIMIT);
        }
        if (results.isEmpty()) {
            // Words too short for the index, words the index leaves out, or simply no match there.
            results = kbDao.searchLike(query.likePattern(), SEARCH_LIMIT);
        }
        return new KbSearchView(query.display(), results, true);
    }

    @Override
    public KbArticle read(SessionUser viewer, long id) {
        requireLoggedIn(viewer);
        KbArticle article = load(id);
        if (article.published()) {
            kbDao.incrementViews(id);
            return article.withViewCount(article.viewCount() + 1);
        }
        if (!maySeeDraft(viewer, article)) {
            // The same answer as for an article that does not exist.
            throw notFound();
        }
        return article;
    }

    // ---- managing ----

    @Override
    public List<KbManageRow> manageList(SessionUser actor, String ip) {
        requireStaff(actor, DENIED_LIST, null, ip);
        return actor.isAdmin() ? kbDao.listAll(MANAGE_LIMIT) : kbDao.listByAuthor(actor.id(), MANAGE_LIMIT);
    }

    @Override
    public List<Category> categories() {
        return categoryDao.findAll();
    }

    @Override
    public KbArticleForm editForm(SessionUser actor, long id, String ip) {
        requireStaff(actor, DENIED_EDIT, id, ip);
        KbArticle article = load(id);
        requireMayEdit(actor, article, ip);
        KbArticleForm form = new KbArticleForm();
        form.setTitle(article.title());
        form.setCategoryId(article.categoryId());
        form.setBody(article.body());
        return form;
    }

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public long create(SessionUser actor, KbArticleForm form, String ip) {
        requireStaff(actor, DENIED_CREATE, null, ip);
        Values values = valuesOf(form);

        // The author is the person logged in, and the DAO always writes a draft.
        long id = kbDao.insert(values.title(), values.body(), values.categoryId(), actor.id());
        // The category id only: the title and the text never go into the audit log.
        auditService.log(actor.id(), "KB_ARTICLE_CREATED", ENTITY, id, "category=" + values.categoryId(), ip);
        return id;
    }

    // The refusal of somebody else's article is a "not found" that is audited: it must stay in the log too.
    @Override
    @Transactional(noRollbackFor = {ForbiddenException.class, NotFoundException.class})
    public boolean update(SessionUser actor, long id, KbArticleForm form, String ip) {
        requireStaff(actor, DENIED_EDIT, id, ip);
        KbArticle article = load(id);
        requireMayEdit(actor, article, ip);
        Values values = valuesOf(form);

        List<String> changed = new ArrayList<>();
        // Compared the way they are stored by this class: stripped, with plain line breaks.
        if (!values.title().equals(UnicodeText.strip(plainLineBreaks(article.title())))) {
            changed.add("title");
        }
        if (!values.body().equals(UnicodeText.strip(plainLineBreaks(article.body())))) {
            changed.add("body");
        }
        if (values.categoryId() != article.categoryId()) {
            changed.add("category");
        }
        if (changed.isEmpty()) {
            // Saved without changing anything: no write, nothing to audit, and a published article stays published.
            return false;
        }

        LocalDateTime now = LocalDateTime.now(clock);
        boolean backToDraft = false;
        if (actor.isAdmin()) {
            if (kbDao.updateByAdmin(id, values.title(), values.body(), values.categoryId(), now) == 0) {
                throw notFound();
            }
        } else {
            // The UPDATE names the author again, and what a technician changed waits for an admin to publish it.
            if (kbDao.updateByAuthor(id, actor.id(), values.title(), values.body(), values.categoryId(), now) == 0) {
                throw notYours(actor, id, ip);
            }
            backToDraft = article.published();
        }
        // Field names only.
        auditService.log(actor.id(), "KB_ARTICLE_UPDATED", ENTITY, id,
                "changed: " + String.join(", ", changed) + (backToDraft ? " draft=true" : ""), ip);
        return true;
    }

    @Override
    @Transactional(noRollbackFor = ForbiddenException.class)
    public boolean setPublished(SessionUser actor, long id, boolean published, String ip) {
        if (actor == null) {
            throw new ForbiddenException("Only admins publish articles");
        }
        if (!actor.isAdmin()) {
            // Before the article is read: a refused person learns nothing about it.
            denied(actor, DENIED_PUBLISH, id, ip);
        }
        load(id);

        // The UPDATE matches only an article in the other state.
        if (kbDao.setPublished(id, published, LocalDateTime.now(clock)) == 0) {
            return false;
        }
        auditService.log(actor.id(), published ? "KB_ARTICLE_PUBLISHED" : "KB_ARTICLE_UNPUBLISHED", ENTITY, id,
                null, ip);
        return true;
    }

    // ---- rules ----

    private static void requireLoggedIn(SessionUser viewer) {
        if (viewer == null) {
            throw new ForbiddenException("Log in to read the knowledge base");
        }
    }

    /** An admin sees every draft; a technician sees their own. A user never sees one. */
    private static boolean maySeeDraft(SessionUser viewer, KbArticle article) {
        return viewer.isAdmin() || (viewer.isTechnician() && article.authorId() == viewer.id());
    }

    /**
     * RoleGuard already keeps users off /kb/manage; this is the second lock. Somebody who
     * gets this far past the first one is recorded, with a fixed code and nothing else.
     */
    private void requireStaff(SessionUser actor, String attempt, Long articleId, String ip) {
        if (actor == null) {
            throw new ForbiddenException("Only staff manage articles");
        }
        if (!actor.isStaff()) {
            denied(actor, attempt, articleId, ip);
        }
    }

    /** An admin edits any article, a technician only their own. */
    private void requireMayEdit(SessionUser actor, KbArticle article, String ip) {
        if (!actor.isAdmin() && article.authorId() != actor.id()) {
            throw notYours(actor, article.id(), ip);
        }
    }

    /**
     * Records the refused attempt, then gives the answer of an article that does not exist:
     * a technician cannot tell somebody else's article from an id that was never used.
     */
    private NotFoundException notYours(SessionUser actor, long articleId, String ip) {
        auditService.log(actor.id(), "KB_ACCESS_DENIED", ENTITY, articleId, DENIED_EDIT, ip);
        return notFound();
    }

    /** Records the refused attempt, then answers with the generic 403 page. */
    private void denied(SessionUser actor, String attempt, Long articleId, String ip) {
        auditService.log(actor.id(), "KB_ACCESS_DENIED", ENTITY, articleId, attempt, ip);
        throw new ForbiddenException("No access to this article");
    }

    private KbArticle load(long id) {
        return kbDao.findById(id).orElseThrow(KbServiceImpl::notFound);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("Article not found");
    }

    // ---- values ----

    /** The controller has already told the person what is wrong; this is the second lock. */
    private Values valuesOf(KbArticleForm form) {
        if (form == null) {
            throw new IllegalArgumentException("The article form is missing");
        }
        String title = text(form.getTitle(), KbArticleForm.TITLE_MIN, KbArticleForm.TITLE_MAX, "title");
        String body = text(form.getBody(), KbArticleForm.BODY_MIN, KbArticleForm.BODY_MAX, "text");
        Long categoryId = form.getCategoryId();
        if (categoryId == null || !categoryDao.exists(categoryId)) {
            throw new IllegalArgumentException("Unknown category");
        }
        return new Values(title, body, categoryId);
    }

    private static String text(String value, int min, int max, String what) {
        // White space as Unicode knows it: a title of no-break or zero-width spaces only holds nothing.
        String trimmed = UnicodeText.strip(plainLineBreaks(value));
        if (trimmed.length() < min || trimmed.length() > max) {
            throw new IllegalArgumentException("The article " + what + " is missing, too short or too long");
        }
        return trimmed;
    }

    /** Every line break as one LF, as the form's editor sends it, so a stored CR LF is not a change. */
    private static String plainLineBreaks(String value) {
        return value == null ? "" : value.replace("\r\n", "\n").replace('\r', '\n');
    }
}
