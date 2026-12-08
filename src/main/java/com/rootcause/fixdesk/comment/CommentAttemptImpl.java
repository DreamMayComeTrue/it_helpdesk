package com.rootcause.fixdesk.comment;

import java.util.function.LongSupplier;

import com.rootcause.fixdesk.common.ForbiddenException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transaction of one attempt to add a comment. It holds no rule: the checks,
 * the insert, the audit row and the notifications are CommentServiceImpl's, and
 * run here so that they are saved together or not at all.
 */
@Service
public class CommentAttemptImpl implements CommentAttempt {

    // A refused attempt is audited and must stay in the log, so it does not roll the transaction back.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW,
            noRollbackFor = {ForbiddenException.class, CommentRefusedException.class})
    public long run(LongSupplier attempt) {
        return attempt.getAsLong();
    }
}
