package com.rootcause.fixdesk.kb;

import java.time.LocalDateTime;

/**
 * One knowledge-base article with the names of its category and its author. Built
 * by the DAO; never bound from a form. Title and body are text a person typed: a
 * template shows them with th:text only.
 *
 * @param updatedAt null until the article is edited, published or unpublished
 */
public record KbArticle(long id, String title, String body, long categoryId, String categoryName, long authorId,
                        String authorName, boolean published, int viewCount, LocalDateTime createdAt,
                        LocalDateTime updatedAt) {

    /** The same article as the reader who has just opened it sees it. */
    public KbArticle withViewCount(int views) {
        return new KbArticle(id, title, body, categoryId, categoryName, authorId, authorName, published, views,
                createdAt, updatedAt);
    }
}
