package com.rootcause.fixdesk.ticket;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcTicketDao implements TicketDao {

    private static final String FIND_BY_ID = """
            SELECT t.id, t.title, t.description, t.category_id, t.location_id, t.incident_id,
                   t.reporter_id, t.assignee_id, t.status, t.priority, t.priority_score, t.priority_source,
                   t.urgency_level, t.form_in_danger, t.form_has_alternative, t.resolution_note,
                   t.rating, t.attachment_path, t.created_at, t.updated_at, t.closed_at,
                   c.name AS category_name, l.name AS location_name, l.building AS location_building,
                   r.name AS reporter_name, a.name AS assignee_name
            FROM tickets t
            JOIN categories c ON c.id = t.category_id
            JOIN locations  l ON l.id = t.location_id
            JOIN users      r ON r.id = t.reporter_id
            LEFT JOIN users a ON a.id = t.assignee_id
            WHERE t.id = ?
            """;

    private static final String FIND_BY_REPORTER = """
            SELECT t.id, t.title, t.status, t.priority, t.urgency_level, t.created_at, t.updated_at,
                   c.name AS category_name, l.name AS location_name, l.building
            FROM tickets t
            JOIN categories c ON c.id = t.category_id
            JOIN locations  l ON l.id = t.location_id
            WHERE t.reporter_id = ?
            ORDER BY t.created_at DESC, t.id DESC
            """;

    private static final String INSERT = """
            INSERT INTO tickets (title, description, category_id, location_id, reporter_id,
                                 status, priority, form_in_danger, form_has_alternative)
            VALUES (?, ?, ?, ?, ?, 'OPEN', 'PENDING', ?, ?)
            """;

    private static final String INSERT_STATUS_HISTORY = """
            INSERT INTO ticket_status_history (ticket_id, from_status, to_status, changed_by, note)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String UPDATE_BY_OWNER_WHILE_OPEN = """
            UPDATE tickets SET title = ?, description = ?, category_id = ?, location_id = ?
            WHERE id = ? AND reporter_id = ? AND status = 'OPEN'
            """;

    private static final String CANCEL_BY_OWNER = """
            UPDATE tickets SET status = 'CANCELLED'
            WHERE id = ? AND reporter_id = ? AND status = ?
            """;

    private static final RowMapper<Ticket> TICKET_MAPPER = (rs, rowNum) -> new Ticket(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("description"),
            rs.getLong("category_id"),
            rs.getLong("location_id"),
            nullableLong(rs, "incident_id"),
            rs.getLong("reporter_id"),
            nullableLong(rs, "assignee_id"),
            rs.getString("status"),
            rs.getString("priority"),
            nullableInt(rs, "priority_score"),
            rs.getString("priority_source"),
            rs.getString("urgency_level"),
            rs.getBoolean("form_in_danger"),
            rs.getBoolean("form_has_alternative"),
            rs.getString("resolution_note"),
            nullableInt(rs, "rating"),
            rs.getString("attachment_path"),
            dateTime(rs, "created_at"),
            dateTime(rs, "updated_at"),
            dateTime(rs, "closed_at"),
            rs.getString("category_name"),
            rs.getString("location_name"),
            rs.getString("location_building"),
            rs.getString("reporter_name"),
            rs.getString("assignee_name"));

    private static final RowMapper<TicketSummary> SUMMARY_MAPPER = (rs, rowNum) -> new TicketSummary(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("status"),
            rs.getString("priority"),
            rs.getString("urgency_level"),
            rs.getString("category_name"),
            rs.getString("location_name"),
            rs.getString("building"),
            dateTime(rs, "created_at"),
            dateTime(rs, "updated_at"));

    private final JdbcTemplate jdbc;

    public JdbcTicketDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Ticket> findById(long id) {
        List<Ticket> rows = jdbc.query(FIND_BY_ID, TICKET_MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public List<TicketSummary> findByReporter(long reporterId) {
        return jdbc.query(FIND_BY_REPORTER, SUMMARY_MAPPER, reporterId);
    }

    @Override
    public long insert(NewTicket ticket) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, ticket.title());
            ps.setString(2, ticket.description());
            ps.setLong(3, ticket.categoryId());
            ps.setLong(4, ticket.locationId());
            ps.setLong(5, ticket.reporterId());
            ps.setBoolean(6, ticket.formInDanger());
            ps.setBoolean(7, ticket.formHasAlternative());
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("tickets insert returned no id");
        }
        return key.longValue();
    }

    @Override
    public void insertStatusHistory(long ticketId, String fromStatus, String toStatus, long changedBy,
                                    String note) {
        jdbc.update(INSERT_STATUS_HISTORY, ticketId, fromStatus, toStatus, changedBy, note);
    }

    @Override
    public int updateByOwnerWhileOpen(long id, long reporterId, String title, String description,
                                      long categoryId, long locationId) {
        return jdbc.update(UPDATE_BY_OWNER_WHILE_OPEN, title, description, categoryId, locationId, id,
                reporterId);
    }

    @Override
    public int cancelByOwner(long id, long reporterId, String expectedStatus) {
        return jdbc.update(CANCEL_BY_OWNER, id, reporterId, expectedStatus);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
