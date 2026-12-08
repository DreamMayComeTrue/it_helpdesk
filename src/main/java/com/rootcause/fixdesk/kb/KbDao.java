package com.rootcause.fixdesk.kb;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * The kb_articles table. The three searches return published articles only. No
 * method deletes an article: taking one away from readers means unpublishing it.
 */
public interface KbDao {

    /**
     * Published articles that match in natural language mode, best match first.
     *
     * @param fulltext {@link KbQuery#fulltext()}: letters, digits and spaces only
     */
    List<KbSearchResult> search(String fulltext, int limit);

    /**
     * Published articles whose title or body contains the text.
     *
     * @param pattern {@link KbQuery#likePattern()}: escaped with "!"
     */
    List<KbSearchResult> searchLike(String pattern, int limit);

    /** Published articles, most viewed first. */
    List<KbSearchResult> latest(int limit);

    /** The article, published or not. The service decides who may see a draft. */
    Optional<KbArticle> findById(long id);

    /** One more view, for a published article only. */
    void incrementViews(long id);

    /** Every article, drafts first, then the most recently changed. */
    List<KbManageRow> listAll(int limit);

    /** The articles of one author, in the same order. */
    List<KbManageRow> listByAuthor(long authorId, int limit);

    /** A new article is always a draft. @return its id */
    long insert(String title, String body, long categoryId, long authorId);

    /** An admin's edit: the article stays published or draft as it was. @return rows changed */
    int updateByAdmin(long id, String title, String body, long categoryId, LocalDateTime at);

    /**
     * A technician's edit: matches only an article of that author, and returns it to draft.
     *
     * @return rows changed; 0 when the article is not this author's
     */
    int updateByAuthor(long id, long authorId, String title, String body, long categoryId, LocalDateTime at);

    /**
     * Publishes or unpublishes, only when the article is in the other state now.
     *
     * @return rows changed; 0 when it was already in that state
     */
    int setPublished(long id, boolean published, LocalDateTime at);
}
