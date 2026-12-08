package com.rootcause.fixdesk.comment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcNotificationDao implements NotificationDao {

    /** is_read is left to the column default, FALSE. */
    private static final String INSERT = "INSERT INTO notifications (user_id, ticket_id, message) VALUES (?, ?, ?)";

    private static final String FIND_BY_USER = """
            SELECT id, ticket_id, message, is_read, created_at FROM notifications
            WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT ?
            """;

    /** The owner is part of the WHERE clause: somebody else's id matches no row. */
    private static final String MARK_READ = "UPDATE notifications SET is_read = TRUE WHERE id = ? AND user_id = ?";

    private static final String MARK_ALL_READ =
            "UPDATE notifications SET is_read = TRUE WHERE user_id = ? AND is_read = FALSE";

    private static final String COUNT_UNREAD =
            "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE";

    /** One alert per ticket, however many people were contacted about it. */
    private static final String BADGE_FOR_STAFF = """
            SELECT (SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE) AS unread,
                   (SELECT COUNT(DISTINCT e.ticket_id) FROM escalations e JOIN tickets t ON t.id = e.ticket_id
                     WHERE e.acknowledged_at IS NULL AND t.status IN ('OPEN','IN_PROGRESS')) AS open_alerts
            """;

    private static final RowMapper<NotificationView> NOTIFICATION_MAPPER = (rs, rowNum) -> {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new NotificationView(
                rs.getLong("id"),
                nullableLong(rs, "ticket_id"),
                rs.getString("message"),
                rs.getBoolean("is_read"),
                createdAt == null ? null : createdAt.toLocalDateTime());
    };

    private static final RowMapper<LayoutBadge> BADGE_MAPPER = (rs, rowNum) -> new LayoutBadge(
            rs.getLong("unread"),
            rs.getLong("open_alerts"));

    private final JdbcTemplate jdbc;

    public JdbcNotificationDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(long userId, Long ticketId, String message) {
        // A null ticket is sent as SQL NULL.
        jdbc.update(INSERT, userId, ticketId, message);
    }

    @Override
    public List<NotificationView> findByUser(long userId, int limit) {
        return jdbc.query(FIND_BY_USER, NOTIFICATION_MAPPER, userId, limit);
    }

    @Override
    public int markRead(long id, long userId) {
        return jdbc.update(MARK_READ, id, userId);
    }

    @Override
    public int markAllRead(long userId) {
        return jdbc.update(MARK_ALL_READ, userId);
    }

    @Override
    public long countUnread(long userId) {
        Long count = jdbc.queryForObject(COUNT_UNREAD, Long.class, userId);
        return count == null ? 0 : count;
    }

    @Override
    public LayoutBadge badgeForStaff(long userId) {
        List<LayoutBadge> rows = jdbc.query(BADGE_FOR_STAFF, BADGE_MAPPER, userId);
        return rows.isEmpty() ? new LayoutBadge(0, 0) : rows.get(0);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
