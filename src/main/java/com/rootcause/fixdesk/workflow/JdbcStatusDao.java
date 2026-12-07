package com.rootcause.fixdesk.workflow;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcStatusDao implements StatusDao {

    /** A technician takes a ticket that is free or already theirs; never one assigned to someone else. */
    private static final String START_AS_TECHNICIAN = """
            UPDATE tickets SET status = 'IN_PROGRESS', assignee_id = ?
            WHERE id = ? AND status = 'OPEN' AND (assignee_id IS NULL OR assignee_id = ?)
            """;

    private static final String START_AS_ADMIN = """
            UPDATE tickets SET status = 'IN_PROGRESS', assignee_id = COALESCE(assignee_id, ?)
            WHERE id = ? AND status = 'OPEN'
            """;

    private static final String RESOLVE_AS_ASSIGNEE = """
            UPDATE tickets SET status = 'RESOLVED', resolution_note = ?
            WHERE id = ? AND status = 'IN_PROGRESS' AND assignee_id = ?
            """;

    private static final String RESOLVE_AS_ADMIN = """
            UPDATE tickets SET status = 'RESOLVED', resolution_note = ?
            WHERE id = ? AND status = 'IN_PROGRESS'
            """;

    private static final String CLOSE_AS_ADMIN =
            "UPDATE tickets SET status = 'CLOSED', closed_at = NOW() WHERE id = ? AND status = 'RESOLVED'";

    private static final String CONFIRM_BY_OWNER = """
            UPDATE tickets SET status = 'CLOSED', closed_at = NOW()
            WHERE id = ? AND status = 'RESOLVED' AND reporter_id = ?
            """;

    private static final String REOPEN_BY_OWNER = """
            UPDATE tickets SET status = 'IN_PROGRESS'
            WHERE id = ? AND status = 'RESOLVED' AND reporter_id = ?
            """;

    /** Once only: a ticket that already has a rating is not matched. */
    private static final String RATE_BY_OWNER = """
            UPDATE tickets SET rating = ?, rating_comment = ?
            WHERE id = ? AND reporter_id = ? AND status = 'CLOSED' AND rating IS NULL
            """;

    /**
     * FOR SHARE makes this a read of what is committed now. A plain SELECT would answer
     * from the moment the transaction first read anything (REPEATABLE READ), and so miss
     * a ticket that was started while this transaction waited for the lock on the person.
     */
    private static final String COUNT_IN_PROGRESS_BY_ASSIGNEE =
            "SELECT COUNT(*) FROM tickets WHERE assignee_id = ? AND status = 'IN_PROGRESS' FOR SHARE";

    private static final String FIND_RATING_COMMENT = "SELECT rating_comment FROM tickets WHERE id = ?";

    private final JdbcTemplate jdbc;

    public JdbcStatusDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int startAsTechnician(long ticketId, long technicianId) {
        return jdbc.update(START_AS_TECHNICIAN, technicianId, ticketId, technicianId);
    }

    @Override
    public int startAsAdmin(long ticketId, long adminId) {
        return jdbc.update(START_AS_ADMIN, adminId, ticketId);
    }

    @Override
    public int resolveAsAssignee(long ticketId, long technicianId, String note) {
        return jdbc.update(RESOLVE_AS_ASSIGNEE, note, ticketId, technicianId);
    }

    @Override
    public int resolveAsAdmin(long ticketId, String note) {
        return jdbc.update(RESOLVE_AS_ADMIN, note, ticketId);
    }

    @Override
    public int closeAsAdmin(long ticketId) {
        return jdbc.update(CLOSE_AS_ADMIN, ticketId);
    }

    @Override
    public int confirmByOwner(long ticketId, long reporterId) {
        return jdbc.update(CONFIRM_BY_OWNER, ticketId, reporterId);
    }

    @Override
    public int reopenByOwner(long ticketId, long reporterId) {
        return jdbc.update(REOPEN_BY_OWNER, ticketId, reporterId);
    }

    @Override
    public int rateByOwner(long ticketId, long reporterId, int rating, String commentOrNull) {
        // A null comment is sent as SQL NULL.
        return jdbc.update(RATE_BY_OWNER, rating, commentOrNull, ticketId, reporterId);
    }

    @Override
    public int countInProgressByAssignee(long assigneeId) {
        Integer count = jdbc.queryForObject(COUNT_IN_PROGRESS_BY_ASSIGNEE, Integer.class, assigneeId);
        return count == null ? 0 : count;
    }

    @Override
    public String findRatingComment(long ticketId) {
        List<String> rows = jdbc.query(FIND_RATING_COMMENT, (rs, rowNum) -> rs.getString("rating_comment"),
                ticketId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
