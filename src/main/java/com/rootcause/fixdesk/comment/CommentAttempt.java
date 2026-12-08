package com.rootcause.fixdesk.comment;

import java.util.function.LongSupplier;

/**
 * Runs one attempt to add a comment in a transaction of its own. Kept apart from
 * CommentService so that each attempt really runs in a new transaction: a call
 * from inside the same class would not open one, and an attempt that lost a
 * deadlock can only be repeated after its transaction has been rolled back.
 */
public interface CommentAttempt {

    /**
     * One attempt, from the lock on the author's row to the notifications. What the attempt
     * returns is committed. An exception leaves this method as it was thrown: after a refusal
     * (no access, ticket closed, posting too fast) what was written, the audit row, is still
     * committed; after anything else nothing of the attempt is kept.
     *
     * @param attempt the work of CommentService.add
     * @return the id of the new comment
     */
    long run(LongSupplier attempt);
}
