package com.rootcause.fixdesk.triage;

import java.util.List;

import com.rootcause.fixdesk.security.SessionUser;

/**
 * The actions the AI proposed (Module 3). Read only: nothing here approves,
 * rejects or runs an action.
 */
public interface AiActionService {

    /**
     * The newest actions this person may see, newest first: an admin sees all of
     * them, a technician those on tickets they may view. Anyone else is refused.
     */
    List<AiActionRow> visibleTo(SessionUser viewer);
}
