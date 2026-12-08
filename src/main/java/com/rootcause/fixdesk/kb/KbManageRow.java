package com.rootcause.fixdesk.kb;

import java.time.LocalDateTime;

/**
 * One row of the manage list: no body, only what the table shows.
 *
 * @param lastChanged when the article was last edited, published or unpublished, or when it was written
 */
public record KbManageRow(long id, String title, String categoryName, String authorName, long authorId,
                          boolean published, int viewCount, LocalDateTime lastChanged) {
}
