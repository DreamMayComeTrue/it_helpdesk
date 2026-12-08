package com.rootcause.fixdesk.kb;

import java.util.List;

/**
 * What the search page shows.
 *
 * @param query    what was searched for, trimmed and cut, to show again in the search box; "" without a search
 * @param results  published articles only
 * @param searched false when nothing was typed and the list is the most-viewed articles
 */
public record KbSearchView(String query, List<KbSearchResult> results, boolean searched) {

    public KbSearchView {
        results = List.copyOf(results);
    }
}
