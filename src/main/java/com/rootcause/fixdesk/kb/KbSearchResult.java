package com.rootcause.fixdesk.kb;

/**
 * One published article in a result list. The snippet is the start of the body,
 * cut by the database, and is shown with th:text like every other article text.
 *
 * @param snippet the first {@link #SNIPPET_LENGTH} characters of the body and one more when
 *                the body has one, which is how a body that goes on is told from one that ends there
 */
public record KbSearchResult(long id, String title, String snippet, String categoryName, int viewCount) {

    /** How many characters of the body a preview shows. The DAO selects one more than this. */
    public static final int SNIPPET_LENGTH = 200;

    /**
     * The first {@link #SNIPPET_LENGTH} characters of the snippet, with three dots only when
     * the body goes on after them. Characters are counted as the database counts them for
     * LEFT(): a character outside the basic plane (an emoji) is one, not two.
     */
    public String preview() {
        if (snippet == null) {
            return "";
        }
        if (snippet.codePointCount(0, snippet.length()) <= SNIPPET_LENGTH) {
            return snippet;
        }
        return snippet.substring(0, snippet.offsetByCodePoints(0, SNIPPET_LENGTH)).stripTrailing() + "...";
    }
}
