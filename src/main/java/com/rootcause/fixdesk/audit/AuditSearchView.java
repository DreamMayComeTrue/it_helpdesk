package com.rootcause.fixdesk.audit;

import java.util.List;

/**
 * Everything the audit search page shows.
 *
 * @param filter      the filters that were really used, after checking
 * @param rows        one page of rows, newest first
 * @param hasNext     true when older rows follow this page
 * @param actors      the choices of the actor filter
 * @param actions     the choices of the action filter: the actions that are in the log
 * @param entityTypes the choices of the entity type filter
 */
public record AuditSearchView(AuditFilter filter, List<AuditRow> rows, boolean hasNext, List<ActorOption> actors,
                              List<String> actions, List<String> entityTypes) {

    /** True when the link to the next, older page is shown: more rows follow and the last page is not reached. */
    public boolean older() {
        return hasNext && filter.page() < AuditFilter.MAX_PAGE;
    }

    /** True when the actor that is filtered on is one of the listed choices. */
    public boolean listsActor() {
        Long actorId = filter.actorId();
        return actorId != null && actors.stream().anyMatch(actor -> actor.id() == actorId);
    }

    /** True when the action that is filtered on is one of the listed choices. */
    public boolean listsAction() {
        return filter.action() != null && actions.contains(filter.action());
    }
}
