package com.rootcause.fixdesk.comment;

import java.time.LocalDateTime;
import java.util.List;

public interface CommentDao {

    /** Appends one comment and returns its id. The time is left to the column default. */
    long insert(long ticketId, long userId, String body);

    /** The comments of one ticket with their authors, oldest first, at most {@code limit}. */
    List<CommentView> findByTicket(long ticketId, int limit);

    /** How many comments this person has posted since {@code since}, on any ticket. */
    int countByUserSince(long userId, LocalDateTime since);
}
