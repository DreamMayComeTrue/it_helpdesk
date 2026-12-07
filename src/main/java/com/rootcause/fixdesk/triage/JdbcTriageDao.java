package com.rootcause.fixdesk.triage;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Every statement is a constant with "?" placeholders. The queue filters and the
 * sort order are fixed text here; nothing from a request is ever put into SQL.
 */
@Repository
public class JdbcTriageDao implements TriageDao {

    private static final String FIND_FOR_ASSESSMENT = """
            SELECT t.id, t.title, t.description, t.status, t.priority, t.priority_source, t.urgency_level,
                   t.form_in_danger, t.form_has_alternative, t.created_at,
                   c.name AS category_name, c.weight AS category_weight,
                   l.name AS location_name, l.building AS building, l.is_critical AS location_critical,
                   r.role AS reporter_role,
                   (SELECT COUNT(*) FROM tickets o
                     WHERE o.location_id = t.location_id AND o.status IN ('OPEN','IN_PROGRESS')) AS active_at_location
            FROM tickets t
            JOIN categories c ON c.id = t.category_id
            JOIN locations  l ON l.id = t.location_id
            JOIN users      r ON r.id = t.reporter_id
            WHERE t.id = ?
            """;

    private static final String FIND_OPEN_FOR_DUPLICATE_CHECK = """
            SELECT t.id, t.title, t.created_at, c.name AS category_name, l.name AS location_name, l.building AS building
            FROM tickets t JOIN categories c ON c.id = t.category_id JOIN locations l ON l.id = t.location_id
            WHERE t.status IN ('OPEN','IN_PROGRESS') AND t.id <> ?
            ORDER BY t.created_at DESC, t.id DESC LIMIT ?
            """;

    /**
     * Tickets without a priority, and tickets whose priority an admin set before the
     * first assessment ran (their safety flags are still NULL). The second kind needs
     * its urgency worked out once; after that its flags are set and it is not read again.
     */
    private static final String FIND_PENDING_IDS = """
            SELECT id FROM tickets WHERE status IN ('OPEN','IN_PROGRESS')
              AND (priority = 'PENDING' OR (priority_source = 'ADMIN' AND danger_now IS NULL))
            ORDER BY created_at, id LIMIT ?
            """;

    /**
     * Never a finished or cancelled ticket, and never one whose priority an admin set.
     * "updated_at = updated_at" keeps the time of the reporter's last change: an
     * assessment is not an edit.
     */
    private static final String APPLY_ASSESSMENT = """
            UPDATE tickets
            SET priority = ?, priority_score = ?, priority_source = ?, danger_now = ?, sole_access_lost = ?,
                urgency_level = ?, updated_at = updated_at
            WHERE id = ? AND status IN ('OPEN','IN_PROGRESS')
              AND (priority_source IS NULL OR priority_source <> 'ADMIN')
            """;

    /**
     * For a ticket whose priority an admin set: the urgency and the two answers only.
     * The priority, its score and its source are not named, so they stay the admin's.
     */
    private static final String APPLY_URGENCY_ONLY = """
            UPDATE tickets
            SET urgency_level = ?, danger_now = ?, sole_access_lost = ?, updated_at = updated_at
            WHERE id = ? AND status IN ('OPEN','IN_PROGRESS')
            """;

    private static final String FIND_URGENCY_FLAGS = "SELECT danger_now, sole_access_lost FROM tickets WHERE id = ?";

    private static final String APPLY_OVERRIDE = """
            UPDATE tickets SET priority = ?, priority_score = ?, priority_source = 'ADMIN', updated_at = updated_at
            WHERE id = ? AND status IN ('OPEN','IN_PROGRESS')
            """;

    /** One statement checks the ticket and the technician together, so neither can change in between. */
    private static final String ASSIGN = """
            UPDATE tickets t JOIN users u ON u.id = ?
            SET t.assignee_id = u.id
            WHERE t.id = ? AND t.status = 'OPEN'
              AND u.role = 'TECHNICIAN' AND u.active = TRUE AND u.duty_status IN ('ON_DUTY','BUSY')
            """;

    private static final String ASSIGNABLE_TECHNICIANS = """
            SELECT id, name, duty_status FROM users
            WHERE role = 'TECHNICIAN' AND active = TRUE AND duty_status IN ('ON_DUTY','BUSY')
            ORDER BY FIELD(duty_status, 'ON_DUTY', 'BUSY'), name
            """;

    private static final String WORKLOAD = """
            SELECT u.id, u.name, u.duty_status,
                   COALESCE(SUM(t.status = 'OPEN'), 0)        AS open_assigned,
                   COALESCE(SUM(t.status = 'IN_PROGRESS'), 0) AS in_progress,
                   COALESCE(SUM(t.status = 'RESOLVED'), 0)    AS awaiting_confirmation
            FROM users u
            LEFT JOIN tickets t ON t.assignee_id = u.id AND t.status IN ('OPEN','IN_PROGRESS','RESOLVED')
            WHERE u.role = 'TECHNICIAN' AND u.active = TRUE
            GROUP BY u.id, u.name, u.duty_status
            ORDER BY u.name
            """;

    /** The reason is the one of the newest decision; a ticket that is still PENDING has none. */
    private static final String QUEUE_SELECT = """
            SELECT t.id, t.title, t.status, t.priority, t.priority_score, t.priority_source, t.urgency_level,
                   t.form_in_danger, t.danger_now, t.created_at, t.assignee_id, t.incident_id,
                   c.name AS category_name, l.name AS location_name, l.building AS building, a.name AS assignee_name,
                   (SELECT d.reason FROM ai_decisions d WHERE d.ticket_id = t.id ORDER BY d.id DESC LIMIT 1) AS reason
            FROM tickets t
            JOIN categories c ON c.id = t.category_id
            JOIN locations  l ON l.id = t.location_id
            LEFT JOIN users a ON a.id = t.assignee_id
            """;

    /** The page order is decided by QueueRanker; this only makes the rows arrive in a steady order. */
    private static final String QUEUE_ORDER = " ORDER BY t.created_at, t.id";

    private static final String WAITING_FOR_TECHNICIAN = QUEUE_SELECT
            + " WHERE t.status = 'OPEN' AND (t.assignee_id IS NULL OR t.assignee_id = ?)" + QUEUE_ORDER;

    private static final String WAITING_ALL = QUEUE_SELECT + " WHERE t.status = 'OPEN'" + QUEUE_ORDER;

    private static final String IN_PROGRESS_FOR = QUEUE_SELECT
            + " WHERE t.status = 'IN_PROGRESS' AND t.assignee_id = ?" + QUEUE_ORDER;

    private static final String IN_PROGRESS_ALL = QUEUE_SELECT + " WHERE t.status = 'IN_PROGRESS'" + QUEUE_ORDER;

    private static final RowMapper<TriageInput> INPUT_MAPPER = (rs, rowNum) -> new TriageInput(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("description"),
            rs.getString("status"),
            rs.getString("priority"),
            rs.getString("priority_source"),
            rs.getString("urgency_level"),
            rs.getBoolean("form_in_danger"),
            rs.getBoolean("form_has_alternative"),
            rs.getTimestamp("created_at").toLocalDateTime(),
            rs.getString("category_name"),
            rs.getInt("category_weight"),
            rs.getString("location_name"),
            rs.getString("building"),
            rs.getBoolean("location_critical"),
            rs.getString("reporter_role"),
            rs.getInt("active_at_location"));

    private static final RowMapper<OpenTicketRef> OPEN_REF_MAPPER = (rs, rowNum) -> new OpenTicketRef(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getTimestamp("created_at").toLocalDateTime(),
            rs.getString("category_name"),
            rs.getString("location_name"),
            rs.getString("building"));

    private static final RowMapper<UrgencyFlags> FLAGS_MAPPER = (rs, rowNum) -> new UrgencyFlags(
            nullableBoolean(rs, "danger_now"),
            nullableBoolean(rs, "sole_access_lost"));

    private static final RowMapper<AssignableTechnician> TECHNICIAN_MAPPER = (rs, rowNum) ->
            new AssignableTechnician(rs.getLong("id"), rs.getString("name"), rs.getString("duty_status"));

    private static final RowMapper<TechnicianWorkload> WORKLOAD_MAPPER = (rs, rowNum) -> new TechnicianWorkload(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("duty_status"),
            rs.getInt("open_assigned"),
            rs.getInt("in_progress"),
            rs.getInt("awaiting_confirmation"));

    private static final RowMapper<QueueRowData> QUEUE_MAPPER = (rs, rowNum) -> new QueueRowData(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("status"),
            rs.getString("priority"),
            nullableInt(rs, "priority_score"),
            rs.getString("priority_source"),
            rs.getString("urgency_level"),
            rs.getBoolean("form_in_danger"),
            nullableBoolean(rs, "danger_now"),
            rs.getTimestamp("created_at").toLocalDateTime(),
            nullableLong(rs, "assignee_id"),
            nullableLong(rs, "incident_id"),
            rs.getString("category_name"),
            rs.getString("location_name"),
            rs.getString("building"),
            rs.getString("assignee_name"),
            rs.getString("reason"));

    private final JdbcTemplate jdbc;

    public JdbcTriageDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- assessment ----

    @Override
    public Optional<TriageInput> findForAssessment(long ticketId) {
        return jdbc.query(FIND_FOR_ASSESSMENT, INPUT_MAPPER, ticketId).stream().findFirst();
    }

    @Override
    public List<OpenTicketRef> findOpenForDuplicateCheck(long excludeId, int limit) {
        return jdbc.query(FIND_OPEN_FOR_DUPLICATE_CHECK, OPEN_REF_MAPPER, excludeId, limit);
    }

    @Override
    public List<Long> findPendingIds(int limit) {
        return jdbc.query(FIND_PENDING_IDS, (rs, rowNum) -> rs.getLong("id"), limit);
    }

    @Override
    public int applyAssessment(long ticketId, String priority, int score, String source, boolean dangerNow,
                               boolean soleAccessLost, String urgencyLevel) {
        return jdbc.update(APPLY_ASSESSMENT, priority, score, source, dangerNow, soleAccessLost, urgencyLevel,
                ticketId);
    }

    @Override
    public int applyUrgencyOnly(long ticketId, String urgencyLevel, boolean dangerNow, boolean soleAccessLost) {
        return jdbc.update(APPLY_URGENCY_ONLY, urgencyLevel, dangerNow, soleAccessLost, ticketId);
    }

    @Override
    public Optional<UrgencyFlags> findUrgencyFlags(long ticketId) {
        return jdbc.query(FIND_URGENCY_FLAGS, FLAGS_MAPPER, ticketId).stream().findFirst();
    }

    // ---- override and assignment ----

    @Override
    public int applyOverride(long ticketId, String priority, int score) {
        return jdbc.update(APPLY_OVERRIDE, priority, score, ticketId);
    }

    @Override
    public int assign(long ticketId, long technicianId) {
        return jdbc.update(ASSIGN, technicianId, ticketId);
    }

    @Override
    public List<AssignableTechnician> assignableTechnicians() {
        return jdbc.query(ASSIGNABLE_TECHNICIANS, TECHNICIAN_MAPPER);
    }

    @Override
    public List<TechnicianWorkload> workload() {
        return jdbc.query(WORKLOAD, WORKLOAD_MAPPER);
    }

    // ---- the queue ----

    @Override
    public List<QueueRowData> waitingForTechnician(long technicianId) {
        return jdbc.query(WAITING_FOR_TECHNICIAN, QUEUE_MAPPER, technicianId);
    }

    @Override
    public List<QueueRowData> waitingAll() {
        return jdbc.query(WAITING_ALL, QUEUE_MAPPER);
    }

    @Override
    public List<QueueRowData> inProgressFor(long technicianId) {
        return jdbc.query(IN_PROGRESS_FOR, QUEUE_MAPPER, technicianId);
    }

    @Override
    public List<QueueRowData> inProgressAll() {
        return jdbc.query(IN_PROGRESS_ALL, QUEUE_MAPPER);
    }

    // ---- columns that may be NULL ----

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Boolean nullableBoolean(ResultSet rs, String column) throws SQLException {
        boolean value = rs.getBoolean(column);
        return rs.wasNull() ? null : value;
    }
}
