package com.rootcause.fixdesk.triage;

import java.util.List;

/** Reads the proposals in ai_actions. Nothing here creates, changes or removes one. */
public interface AiActionDao {

    /** The newest proposals first. */
    List<AiActionRecord> findRecent(int limit);
}
