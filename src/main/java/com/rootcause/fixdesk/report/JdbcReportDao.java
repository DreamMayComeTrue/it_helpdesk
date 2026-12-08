package com.rootcause.fixdesk.report;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Read-only. Every statement is a constant with "?" for each value; no column,
 * order or table is ever chosen by a request. The four counts that are grouped by
 * a status, a priority or a source have no LIMIT: a CHECK of the schema allows
 * five, five and three values, so they return at most five rows.
 */
@Repository
public class JdbcReportDao implements ReportDao {

    /** Covered by idx_tickets_queue (status, priority, created_at). */
    private static final String STATUS_COUNTS = """
            SELECT t.status AS k, COUNT(*) AS n FROM tickets t
            WHERE t.created_at >= ? AND t.created_at < ? GROUP BY t.status
            """;

    /** Covered by idx_tickets_queue. */
    private static final String PRIORITY_COUNTS = """
            SELECT t.priority AS k, COUNT(*) AS n FROM tickets t
            WHERE t.created_at >= ? AND t.created_at < ? GROUP BY t.priority
            """;

    /** The range is part of the join, so a category without a ticket in the range still has its row. */
    private static final String CATEGORY_COUNTS = """
            SELECT c.name AS k, COUNT(t.id) AS n FROM categories c
            LEFT JOIN tickets t ON t.category_id = c.id AND t.created_at >= ? AND t.created_at < ?
            GROUP BY c.id, c.name ORDER BY c.name, c.id LIMIT ?
            """;

    /** A table scan bounded by the range (there is no index on created_at alone). */
    private static final String SOURCE_COUNTS = """
            SELECT t.priority_source AS k, COUNT(*) AS n FROM tickets t
            WHERE t.created_at >= ? AND t.created_at < ? GROUP BY t.priority_source
            """;

    /** Covered by idx_tickets_queue. */
    private static final String CREATED_PER_DAY = """
            SELECT DATE(t.created_at) AS d, COUNT(*) AS n FROM tickets t
            WHERE t.created_at >= ? AND t.created_at < ? GROUP BY DATE(t.created_at) ORDER BY d LIMIT ?
            """;

    /** A scan of the history bounded by the range (there is no index on changed_at). */
    private static final String RESOLVED_PER_DAY = """
            SELECT DATE(h.changed_at) AS d, COUNT(*) AS n FROM ticket_status_history h
            WHERE h.to_status = 'RESOLVED' AND h.changed_at >= ? AND h.changed_at < ?
            GROUP BY DATE(h.changed_at) ORDER BY d LIMIT ?
            """;

    /** The index of the assignee_id foreign key. An admin appears only when they hold a ticket of the range. */
    private static final String STAFF = """
            SELECT u.id, u.name, u.role, u.active, COUNT(t.id) AS assigned,
                   COALESCE(SUM(t.status IN ('OPEN','IN_PROGRESS')), 0) AS open_now,
                   COALESCE(SUM(t.status IN ('RESOLVED','CLOSED')), 0) AS resolved,
                   AVG(t.rating) AS avg_rating, COUNT(t.rating) AS ratings
            FROM users u LEFT JOIN tickets t ON t.assignee_id = u.id AND t.created_at >= ? AND t.created_at < ?
            WHERE u.role IN ('TECHNICIAN','ADMIN')
            GROUP BY u.id, u.name, u.role, u.active
            HAVING u.role = 'TECHNICIAN' OR COUNT(t.id) > 0
            ORDER BY u.name, u.id LIMIT ?
            """;

    private static final String RATING = """
            SELECT AVG(t.rating) AS avg_rating, COUNT(t.rating) AS ratings FROM tickets t
            WHERE t.created_at >= ? AND t.created_at < ? AND t.rating IS NOT NULL
            """;

    /** The index of the assignee_id foreign key. */
    private static final String MY_STATUS_COUNTS = """
            SELECT t.status AS k, COUNT(*) AS n FROM tickets t
            WHERE t.assignee_id = ? AND t.created_at >= ? AND t.created_at < ? GROUP BY t.status
            """;

    /** The index of the changed_by foreign key. */
    private static final String MY_RESOLVED_PER_DAY = """
            SELECT DATE(h.changed_at) AS d, COUNT(*) AS n FROM ticket_status_history h
            WHERE h.to_status = 'RESOLVED' AND h.changed_by = ? AND h.changed_at >= ? AND h.changed_at < ?
            GROUP BY DATE(h.changed_at) ORDER BY d LIMIT ?
            """;

    private static final String MY_RATING = """
            SELECT AVG(t.rating) AS avg_rating, COUNT(t.rating) AS ratings FROM tickets t
            WHERE t.assignee_id = ? AND t.created_at >= ? AND t.created_at < ? AND t.rating IS NOT NULL
            """;

    /** No reporter, no description, no note: see TicketExportRow. */
    private static final String EXPORT_TICKETS = """
            SELECT t.id, t.created_at, t.title, c.name AS category, l.building, l.name AS location, t.status,
                   t.priority, t.priority_source, t.urgency_level, a.name AS assignee, t.closed_at, t.rating
            FROM tickets t JOIN categories c ON c.id = t.category_id JOIN locations l ON l.id = t.location_id
            LEFT JOIN users a ON a.id = t.assignee_id
            WHERE t.created_at >= ? AND t.created_at < ?
            ORDER BY t.created_at, t.id LIMIT ?
            """;

    /** The stored value as key and as label, no colour: the service names and colours the rows. */
    private static final RowMapper<CountRow> COUNT_MAPPER = (rs, rowNum) -> {
        String key = rs.getString("k");
        return new CountRow(key, key, rs.getLong("n"), null);
    };

    private static final RowMapper<DayCount> DAY_MAPPER = (rs, rowNum) -> new DayCount(
            rs.getDate("d").toLocalDate(),
            rs.getLong("n"));

    private static final RowMapper<StaffRow> STAFF_MAPPER = (rs, rowNum) -> new StaffRow(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("role"),
            rs.getBoolean("active"),
            rs.getLong("assigned"),
            rs.getLong("open_now"),
            rs.getLong("resolved"),
            average(rs),
            rs.getLong("ratings"));

    private static final RowMapper<RatingSummary> RATING_MAPPER = (rs, rowNum) -> new RatingSummary(
            average(rs),
            rs.getLong("ratings"));

    private static final RowMapper<TicketExportRow> EXPORT_MAPPER = (rs, rowNum) -> new TicketExportRow(
            rs.getLong("id"),
            dateTime(rs, "created_at"),
            rs.getString("title"),
            rs.getString("category"),
            rs.getString("building"),
            rs.getString("location"),
            rs.getString("status"),
            rs.getString("priority"),
            rs.getString("priority_source"),
            rs.getString("urgency_level"),
            rs.getString("assignee"),
            dateTime(rs, "closed_at"),
            rating(rs));

    private final JdbcTemplate jdbc;

    public JdbcReportDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<CountRow> statusCounts(LocalDateTime start, LocalDateTime end) {
        return jdbc.query(STATUS_COUNTS, COUNT_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end));
    }

    @Override
    public List<CountRow> priorityCounts(LocalDateTime start, LocalDateTime end) {
        return jdbc.query(PRIORITY_COUNTS, COUNT_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end));
    }

    @Override
    public List<CountRow> categoryCounts(LocalDateTime start, LocalDateTime end, int limit) {
        return jdbc.query(CATEGORY_COUNTS, COUNT_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end), limit);
    }

    @Override
    public List<CountRow> sourceCounts(LocalDateTime start, LocalDateTime end) {
        return jdbc.query(SOURCE_COUNTS, COUNT_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end));
    }

    @Override
    public List<DayCount> createdPerDay(LocalDateTime start, LocalDateTime end, int limit) {
        return jdbc.query(CREATED_PER_DAY, DAY_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end), limit);
    }

    @Override
    public List<DayCount> resolvedPerDay(LocalDateTime start, LocalDateTime end, int limit) {
        return jdbc.query(RESOLVED_PER_DAY, DAY_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end), limit);
    }

    @Override
    public List<StaffRow> staff(LocalDateTime start, LocalDateTime end, int limit) {
        return jdbc.query(STAFF, STAFF_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end), limit);
    }

    @Override
    public RatingSummary rating(LocalDateTime start, LocalDateTime end) {
        return firstOrNone(jdbc.query(RATING, RATING_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end)));
    }

    @Override
    public List<CountRow> myStatusCounts(long assigneeId, LocalDateTime start, LocalDateTime end) {
        return jdbc.query(MY_STATUS_COUNTS, COUNT_MAPPER, assigneeId, Timestamp.valueOf(start),
                Timestamp.valueOf(end));
    }

    @Override
    public List<DayCount> myResolvedPerDay(long userId, LocalDateTime start, LocalDateTime end, int limit) {
        return jdbc.query(MY_RESOLVED_PER_DAY, DAY_MAPPER, userId, Timestamp.valueOf(start), Timestamp.valueOf(end),
                limit);
    }

    @Override
    public RatingSummary myRating(long assigneeId, LocalDateTime start, LocalDateTime end) {
        return firstOrNone(jdbc.query(MY_RATING, RATING_MAPPER, assigneeId, Timestamp.valueOf(start),
                Timestamp.valueOf(end)));
    }

    @Override
    public List<TicketExportRow> ticketsForExport(LocalDateTime start, LocalDateTime end, int limit) {
        return jdbc.query(EXPORT_TICKETS, EXPORT_MAPPER, Timestamp.valueOf(start), Timestamp.valueOf(end), limit);
    }

    /** An aggregate without GROUP BY always gives one row; "no rating" is that row with a null mean. */
    private static RatingSummary firstOrNone(List<RatingSummary> rows) {
        return rows == null || rows.isEmpty() ? new RatingSummary(null, 0) : rows.get(0);
    }

    private static Double average(ResultSet rs) throws SQLException {
        BigDecimal value = rs.getBigDecimal("avg_rating");
        return value == null ? null : value.doubleValue();
    }

    private static Integer rating(ResultSet rs) throws SQLException {
        int value = rs.getInt("rating");
        return rs.wasNull() ? null : value;
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
