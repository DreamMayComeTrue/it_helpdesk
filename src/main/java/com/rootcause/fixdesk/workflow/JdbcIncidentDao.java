package com.rootcause.fixdesk.workflow;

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
public class JdbcIncidentDao implements IncidentDao {

    /** The status is left to the column default, OPEN. */
    private static final String INSERT = "INSERT INTO incidents (title, location_id, created_by) VALUES (?, ?, ?)";

    private static final String FIND_BY_ID = """
            SELECT i.id, i.title, i.location_id, i.status, i.created_by, i.created_at, i.resolved_at,
                   l.name AS location_name, l.building AS building, u.name AS created_by_name
            FROM incidents i LEFT JOIN locations l ON l.id = i.location_id JOIN users u ON u.id = i.created_by
            WHERE i.id = ?
            """;

    private static final String FIND_ALL = """
            SELECT i.id, i.title, i.status, i.created_at, i.resolved_at,
                   l.name AS location_name, l.building AS building, u.name AS created_by_name,
                   (SELECT COUNT(*) FROM tickets t WHERE t.incident_id = i.id) AS ticket_count,
                   (SELECT COUNT(*) FROM tickets t WHERE t.incident_id = i.id
                                                    AND t.status IN ('OPEN','IN_PROGRESS')) AS active_count
            FROM incidents i LEFT JOIN locations l ON l.id = i.location_id JOIN users u ON u.id = i.created_by
            ORDER BY (i.status = 'OPEN') DESC, i.created_at DESC, i.id DESC
            """;

    private static final String FIND_TICKETS = """
            SELECT t.id, t.title, t.status, t.priority, t.reporter_id, t.assignee_id, a.name AS assignee_name
            FROM tickets t LEFT JOIN users a ON a.id = t.assignee_id
            WHERE t.incident_id = ? ORDER BY t.created_at, t.id
            """;

    private static final String FIND_UNLINKED_ACTIVE = """
            SELECT t.id, t.title, t.status, t.assignee_id, t.location_id, t.category_id, t.created_at,
                   l.name AS location_name, l.building AS building, c.name AS category_name
            FROM tickets t JOIN locations l ON l.id = t.location_id JOIN categories c ON c.id = t.category_id
            WHERE t.incident_id IS NULL AND t.status IN ('OPEN','IN_PROGRESS')
            ORDER BY t.created_at, t.id
            """;

    /** One statement checks the ticket and the incident together, so neither can change in between. */
    private static final String LINK = """
            UPDATE tickets SET incident_id = ?
            WHERE id = ? AND incident_id IS NULL AND status IN ('OPEN','IN_PROGRESS')
              AND EXISTS (SELECT 1 FROM incidents i WHERE i.id = ? AND i.status = 'OPEN')
            """;

    /** As for a link: nothing is taken out of an incident that was resolved a moment ago. */
    private static final String DETACH = """
            UPDATE tickets SET incident_id = NULL
            WHERE id = ? AND incident_id = ?
              AND EXISTS (SELECT 1 FROM incidents i WHERE i.id = ? AND i.status = 'OPEN')
            """;

    private static final String COUNT_ACTIVE_TICKETS =
            "SELECT COUNT(*) FROM tickets WHERE incident_id = ? AND status IN ('OPEN','IN_PROGRESS')";

    /**
     * The same statement looks for a linked ticket that is still active, so a ticket
     * linked between a count and this UPDATE can never end up on a resolved incident.
     */
    private static final String MARK_RESOLVED = """
            UPDATE incidents SET status = 'RESOLVED', resolved_at = NOW()
            WHERE id = ? AND status = 'OPEN'
              AND NOT EXISTS (SELECT 1 FROM tickets t
                               WHERE t.incident_id = ? AND t.status IN ('OPEN','IN_PROGRESS'))
            """;

    private static final RowMapper<Incident> INCIDENT_MAPPER = (rs, rowNum) -> new Incident(
            rs.getLong("id"),
            rs.getString("title"),
            nullableLong(rs, "location_id"),
            rs.getString("status"),
            rs.getLong("created_by"),
            dateTime(rs, "created_at"),
            dateTime(rs, "resolved_at"),
            rs.getString("location_name"),
            rs.getString("building"),
            rs.getString("created_by_name"));

    private static final RowMapper<IncidentSummary> SUMMARY_MAPPER = (rs, rowNum) -> new IncidentSummary(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("status"),
            dateTime(rs, "created_at"),
            dateTime(rs, "resolved_at"),
            rs.getString("location_name"),
            rs.getString("building"),
            rs.getString("created_by_name"),
            rs.getInt("ticket_count"),
            rs.getInt("active_count"));

    private static final RowMapper<LinkedTicket> LINKED_MAPPER = (rs, rowNum) -> new LinkedTicket(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("status"),
            rs.getString("priority"),
            rs.getLong("reporter_id"),
            nullableLong(rs, "assignee_id"),
            rs.getString("assignee_name"));

    private static final RowMapper<UnlinkedTicket> UNLINKED_MAPPER = (rs, rowNum) -> new UnlinkedTicket(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("status"),
            nullableLong(rs, "assignee_id"),
            rs.getLong("location_id"),
            rs.getLong("category_id"),
            dateTime(rs, "created_at"),
            rs.getString("location_name"),
            rs.getString("building"),
            rs.getString("category_name"));

    private final JdbcTemplate jdbc;

    public JdbcIncidentDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(String title, Long locationIdOrNull, long createdBy) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            if (locationIdOrNull == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, locationIdOrNull);
            }
            ps.setLong(3, createdBy);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("incidents insert returned no id");
        }
        return key.longValue();
    }

    @Override
    public Optional<Incident> findById(long id) {
        List<Incident> rows = jdbc.query(FIND_BY_ID, INCIDENT_MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public List<IncidentSummary> findAll() {
        return jdbc.query(FIND_ALL, SUMMARY_MAPPER);
    }

    @Override
    public List<LinkedTicket> findTickets(long incidentId) {
        return jdbc.query(FIND_TICKETS, LINKED_MAPPER, incidentId);
    }

    @Override
    public List<UnlinkedTicket> findUnlinkedActive() {
        return jdbc.query(FIND_UNLINKED_ACTIVE, UNLINKED_MAPPER);
    }

    @Override
    public int link(long ticketId, long incidentId) {
        return jdbc.update(LINK, incidentId, ticketId, incidentId);
    }

    @Override
    public int detach(long ticketId, long incidentId) {
        return jdbc.update(DETACH, ticketId, incidentId, incidentId);
    }

    @Override
    public int countActiveTickets(long incidentId) {
        Integer count = jdbc.queryForObject(COUNT_ACTIVE_TICKETS, Integer.class, incidentId);
        return count == null ? 0 : count;
    }

    @Override
    public int markResolved(long incidentId) {
        return jdbc.update(MARK_RESOLVED, incidentId, incidentId);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
