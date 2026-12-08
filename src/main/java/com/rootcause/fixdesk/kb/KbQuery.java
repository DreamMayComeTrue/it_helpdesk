package com.rootcause.fixdesk.kb;

/**
 * What a person typed into the search box, made safe for the two searches. The
 * text is data: it only ever reaches the database as a bound parameter, and it
 * never chooses the search mode.
 * <ul>
 *   <li>{@link #display()}: trimmed and cut to 100 characters, to show again in the box.</li>
 *   <li>{@link #fulltext()}: letters, digits and single spaces only, for a natural language
 *       MATCH. Every full-text operator (+ - &lt; &gt; ( ) ~ * " @) is gone.</li>
 *   <li>{@link #likePattern()}: the display text between two "%", with "!" as the escape
 *       character, for LIKE ? ESCAPE '!'.</li>
 * </ul>
 */
public final class KbQuery {

    /** The search box has the same maxlength. */
    public static final int MAX_LENGTH = 100;
    /** InnoDB does not index a shorter word (innodb_ft_min_token_size, default 3). */
    static final int MIN_TOKEN_LENGTH = 3;
    /** The escape character named in the SQL: LIKE ? ESCAPE '!'. */
    static final char LIKE_ESCAPE = '!';

    private final String display;
    private final String fulltext;
    private final String likePattern;

    private KbQuery(String display) {
        this.display = display;
        this.fulltext = lettersAndDigitsOnly(display);
        this.likePattern = "%" + escapeForLike(display) + "%";
    }

    /** @param raw the request parameter as it arrived; null when there was none */
    public static KbQuery of(String raw) {
        String text = raw == null ? "" : raw.strip();
        if (text.length() > MAX_LENGTH) {
            int end = MAX_LENGTH;
            // Never half of a character that takes two chars.
            if (Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            text = text.substring(0, end).strip();
        }
        return new KbQuery(text);
    }

    private static String lettersAndDigitsOnly(String text) {
        return text.replaceAll("[^\\p{L}\\p{N} ]", " ").trim().replaceAll(" {2,}", " ");
    }

    private static String escapeForLike(String text) {
        StringBuilder escaped = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == LIKE_ESCAPE || c == '%' || c == '_') {
                escaped.append(LIKE_ESCAPE);
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    /** Trimmed and at most 100 characters. Text a person typed: show it with th:text only. */
    public String display() {
        return display;
    }

    /** Letters, digits and single spaces. Empty when the query had nothing else. */
    public String fulltext() {
        return fulltext;
    }

    /** For LIKE ? ESCAPE '!': a "%", "_" or "!" the person typed matches only itself. */
    public String likePattern() {
        return likePattern;
    }

    /** True when nothing was typed. */
    public boolean empty() {
        return display.isEmpty();
    }

    /** True when at least one word is long enough for the full-text index to know it. */
    public boolean fulltextUsable() {
        for (String token : fulltext.split(" ")) {
            if (token.codePointCount(0, token.length()) >= MIN_TOKEN_LENGTH) {
                return true;
            }
        }
        return false;
    }
}
