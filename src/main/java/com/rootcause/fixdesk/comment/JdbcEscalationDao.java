package com.rootcause.fixdesk.comment;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcEscalationDao implements EscalationDao {

    /** FOR UPDATE locks the row it reads until the surrounding transaction ends. */
    private static final String LOCK_TICKET =
            "SELECT id, status, urgency_level FROM tickets WHERE id = ? FOR UPDATE";

    private static final String COUNT_BY_TICKET_AND_LEVEL =
            "SELECT COUNT(*) FROM escalations WHERE ticket_id = ? AND level = ?";

    /** ON_DUTY before BUSY; never OFF_DUTY or ON_LEAVE, and never a deactivated account. */
    private static final String FIRST_ON_DUTY = """
            SELECT id FROM users WHERE role = ? AND active = TRUE AND duty_status IN ('ON_DUTY','BUSY')
            ORDER BY CASE duty_status WHEN 'ON_DUTY' THEN 0 ELSE 1 END, id LIMIT 1
            """;

    private static final String ACTIVE_ADMINS =
            "SELECT id FROM users WHERE role = 'ADMIN' AND active = TRUE ORDER BY id";

    private static final String INSERT_STEP = """
            INSERT INTO escalations (ticket_id, level, step, contacted_id, channel, sent_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    private static final String FIND_BY_ID =
            "SELECT id, ticket_id, level, acknowledged_at FROM escalations WHERE id = ?";

    /** Once only: a row that somebody acknowledged already is not matched. */
    private static final String ACKNOWLEDGE_TICKET = """
            UPDATE escalations SET acknowledged_at = ?, acknowledged_by = ?
            WHERE ticket_id = ? AND acknowledged_at IS NULL
            """;

    /**
     * The alerts that wait: nobody has acknowledged the row and its ticket is still OPEN or
     * IN_PROGRESS. The WHERE clause is, word for word, the one JdbcNotificationDao counts the
     * banner with, so the page and the banner never disagree. Oldest first: the alert that
     * has waited longest is never pushed out by newer rows. No title and no description:
     * the page is shown to staff who may not open the ticket.
     */
    private static final String WAITING = """
            SELECT e.id, e.ticket_id, e.level, e.step, e.channel, e.sent_at, e.acknowledged_at,
                   c.name AS contacted_name, a.name AS acknowledged_by_name,
                   t.status AS ticket_status, l.building AS location_building, l.name AS location_name
            FROM escalations e JOIN tickets t ON t.id = e.ticket_id JOIN locations l ON l.id = t.location_id
            LEFT JOIN users c ON c.id = e.contacted_id LEFT JOIN users a ON a.id = e.acknowledged_by
            WHERE e.acknowledged_at IS NULL AND t.status IN ('OPEN','IN_PROGRESS')
            ORDER BY e.sent_at, e.id LIMIT ?
            """;

    /** Every waiting row, with the same WHERE clause as the list above. */
    private static final String COUNT_WAITING = """
            SELECT COUNT(*) FROM escalations e JOIN tickets t ON t.id = e.ticket_id
            WHERE e.acknowledged_at IS NULL AND t.status IN ('OPEN','IN_PROGRESS')
            """;

    /** Everything that does not wait: acknowledged, or the ticket is no longer OPEN or IN_PROGRESS. */
    private static final String RECENT = """
            SELECT e.id, e.ticket_id, e.level, e.step, e.channel, e.sent_at, e.acknowledged_at,
                   c.name AS contacted_name, a.name AS acknowledged_by_name,
                   t.status AS ticket_status, l.building AS location_building, l.name AS location_name
            FROM escalations e JOIN tickets t ON t.id = e.ticket_id JOIN locations l ON l.id = t.location_id
            LEFT JOIN users c ON c.id = e.contacted_id LEFT JOIN users a ON a.id = e.acknowledged_by
            WHERE NOT (e.acknowledged_at IS NULL AND t.status IN ('OPEN','IN_PROGRESS'))
            ORDER BY e.sent_at DESC, e.id DESC LIMIT ?
            """;

    private static final RowMapper<TicketUrgencyState> STATE_MAPPER = (rs, rowNum) -> new TicketUrgencyState(
            rs.getLong("id"),
            rs.getString("status"),
            rs.getString("urgency_level"));

    private static final RowMapper<EscalationRef> REF_MAPPER = (rs, rowNum) -> new EscalationRef(
            rs.getLong("id"),
            rs.getLong("ticket_id"),
            rs.getString("level"),
            dateTime(rs, "acknowledged_at"));

    private static final RowMapper<AlertRow> ALERT_MAPPER = (rs, rowNum) -> new AlertRow(
            rs.getLong("id"),
            rs.getLong("ticket_id"),
            rs.getString("level"),
            rs.getInt("step"),
            rs.getString("channel"),
            dateTime(rs, "sent_at"),
            rs.getString("contacted_name"),
            dateTime(rs, "acknowledged_at"),
            rs.getString("acknowledged_by_name"),
            rs.getString("ticket_status"),
            rs.getString("location_building"),
            rs.getString("location_name"));

    private final JdbcTemplate jdbc;

    public JdbcEscalationDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<TicketUrgencyState> lockTicket(long ticketId) {
        List<TicketUrgencyState> rows = jdbc.query(LOCK_TICKET, STATE_MAPPER, ticketId);
        return rows.stream().findFirst();
    }

    @Override
    public boolean exists(long ticketId, String level) {
        Integer count = jdbc.queryForObject(COUNT_BY_TICKET_AND_LEVEL, Integer.class, ticketId, level);
        return count != null && count > 0;
    }

    @Override
    public Optional<Long> firstOnDuty(String role) {
        List<Long> rows = jdbc.query(FIRST_ON_DUTY, (rs, rowNum) -> rs.getLong("id"), role);
        return rows.stream().findFirst();
    }

    @Override
    public List<Long> activeAdmins() {
        return jdbc.query(ACTIVE_ADMINS, (rs, rowNum) -> rs.getLong("id"));
    }

    @Override
    public long insertStep(long ticketId, String level, int step, Long contactedId, String channel,
                           LocalDateTime sentAt) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_STEP, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, ticketId);
            ps.setString(2, level);
            ps.setInt(3, step);
            if (contactedId == null) {
                ps.setNull(4, Types.BIGINT);
            } else {
                ps.setLong(4, contactedId);
            }
            ps.setString(5, channel);
            ps.setTimestamp(6, Timestamp.valueOf(sentAt));
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("escalations insert returned no id");
        }
        return key.longValue();
    }

    @Override
    public Optional<EscalationRef> findById(long id) {
        List<EscalationRef> rows = jdbc.query(FIND_BY_ID, REF_MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public int acknowledgeTicket(long ticketId, long userId, LocalDateTime at) {
        return jdbc.update(ACKNOWLEDGE_TICKET, Timestamp.valueOf(at), userId, ticketId);
    }

    @Override
    public List<AlertRow> waiting(int limit) {
        return jdbc.query(WAITING, ALERT_MAPPER, limit);
    }

    @Override
    public long countWaiting() {
        Long count = jdbc.queryForObject(COUNT_WAITING, Long.class);
        return count == null ? 0 : count;
    }

    @Override
    public List<AlertRow> recent(int limit) {
        return jdbc.query(RECENT, ALERT_MAPPER, limit);
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
