package com.rootcause.fixdesk.audit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

/**
 * Every statement is a constant and every value a bound parameter: no filter
 * chooses a column, an order or a piece of SQL. A filter that is not set is
 * bound as a typed NULL and switched off by its own "? IS NULL OR" test.
 */
@Repository
public class JdbcAuditQueryDao implements AuditQueryDao {

    /**
     * The date range and the order use idx_audit_created (created_at); the other
     * filters are checked on the rows of that range. The security events are a
     * fixed list written here, never a value from a request: refusals, logins,
     * changes of an account, a role or a credential, exports, and an alert that
     * could not be raised.
     */
    private static final String SEARCH = """
            SELECT a.id, a.created_at, a.actor_id, u.name AS actor_name, u.role AS actor_role, a.action,
                   a.entity_type, a.entity_id, a.detail, a.ip_address
            FROM audit_log a LEFT JOIN users u ON u.id = a.actor_id
            WHERE a.created_at >= ? AND a.created_at < ?
              AND (? IS NULL OR a.actor_id = ?)
              AND (? = FALSE OR a.actor_id IS NULL)
              AND (? IS NULL OR a.action = ?)
              AND (? IS NULL OR a.entity_type = ?)
              AND (? IS NULL OR a.entity_id = ?)
              AND (? = FALSE OR a.action IN ('ACCESS_DENIED','CSRF_REJECTED','LOGIN_SUCCESS','LOGIN_FAILED','LOGIN_LOCKED',
                   'LOGOUT','PASSWORD_CHANGED','PASSWORD_CHANGE_FAILED','PASSWORD_CHANGE_LOCKED','VOICE_PIN_SET_FAILED',
                   'VOICE_PIN_SET_LOCKED','TICKET_ACCESS_DENIED','KB_ACCESS_DENIED','ALERT_ACCESS_DENIED',
                   'NOTIFICATION_READ_REFUSED','ADMIN_PROTECTION_REFUSED','USER_ROLE_CHANGED','USER_CREATED',
                   'USER_REGISTERED','USER_UPDATED','USER_DEACTIVATED','USER_REACTIVATED','VOICE_PIN_SET',
                   'VOICE_PIN_CLEARED','REPORT_EXPORTED','ESCALATION_FAILED'))
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT ? OFFSET ?
            """;

    /** The users table is small. The email is not read. */
    private static final String ACTORS = "SELECT id, name, role FROM users ORDER BY name, id LIMIT ?";

    /** A scan of audit_log; acceptable at this size (later: an index on action). */
    private static final String ACTIONS = "SELECT DISTINCT action FROM audit_log ORDER BY action LIMIT ?";

    private static final String TICKET = "SELECT id, title, status, priority, created_at FROM tickets WHERE id = ?";

    /** A scan of audit_log: there is no index on (entity_type, entity_id) yet. */
    private static final String FOR_TICKET = """
            SELECT a.id, a.created_at, a.actor_id, u.name AS actor_name, u.role AS actor_role, a.action,
                   a.entity_type, a.entity_id, a.detail, a.ip_address
            FROM audit_log a LEFT JOIN users u ON u.id = a.actor_id
            WHERE a.entity_type = 'TICKET' AND a.entity_id = ?
            ORDER BY a.created_at, a.id LIMIT ?
            """;

    private static final String DECISIONS = """
            SELECT created_at, priority, score, reason, source, model, danger_now, sole_access_lost
            FROM ai_decisions WHERE ticket_id = ? ORDER BY created_at, id LIMIT ?
            """;

    private static final String ESCALATIONS = """
            SELECT e.id, e.level, e.step, e.channel, c.name AS contacted_name, e.sent_at, e.acknowledged_at,
                   k.name AS acknowledged_name
            FROM escalations e LEFT JOIN users c ON c.id = e.contacted_id LEFT JOIN users k ON k.id = e.acknowledged_by
            WHERE e.ticket_id = ? ORDER BY e.sent_at, e.id LIMIT ?
            """;

    /** The payload column is left out on purpose. */
    private static final String AI_ACTIONS = """
            SELECT x.id, x.action_type, x.status, x.channel, x.proposed_at, x.expires_at, x.decided_at, x.executed_at,
                   u.name AS approved_by_name
            FROM ai_actions x LEFT JOIN users u ON u.id = x.approved_by
            WHERE x.ticket_id = ? ORDER BY x.proposed_at, x.id LIMIT ?
            """;

    private static final RowMapper<AuditRow> AUDIT_MAPPER = (rs, rowNum) -> new AuditRow(
            rs.getLong("id"),
            dateTime(rs, "created_at"),
            nullableLong(rs, "actor_id"),
            rs.getString("actor_name"),
            rs.getString("actor_role"),
            rs.getString("action"),
            rs.getString("entity_type"),
            nullableLong(rs, "entity_id"),
            rs.getString("detail"),
            rs.getString("ip_address"));

    private static final RowMapper<ActorOption> ACTOR_MAPPER = (rs, rowNum) -> new ActorOption(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("role"));

    private static final RowMapper<String> ACTION_MAPPER = (rs, rowNum) -> rs.getString("action");

    private static final RowMapper<TicketHeader> TICKET_MAPPER = (rs, rowNum) -> new TicketHeader(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("status"),
            rs.getString("priority"),
            dateTime(rs, "created_at"));

    private static final RowMapper<DecisionRow> DECISION_MAPPER = (rs, rowNum) -> new DecisionRow(
            dateTime(rs, "created_at"),
            rs.getString("priority"),
            rs.getInt("score"),
            rs.getString("reason"),
            rs.getString("source"),
            rs.getString("model"),
            rs.getObject("danger_now", Boolean.class),
            rs.getObject("sole_access_lost", Boolean.class));

    private static final RowMapper<EscalationRow> ESCALATION_MAPPER = (rs, rowNum) -> new EscalationRow(
            rs.getLong("id"),
            rs.getString("level"),
            rs.getInt("step"),
            rs.getString("channel"),
            rs.getString("contacted_name"),
            dateTime(rs, "sent_at"),
            dateTime(rs, "acknowledged_at"),
            rs.getString("acknowledged_name"));

    private static final RowMapper<AiActionRow> AI_ACTION_MAPPER = (rs, rowNum) -> new AiActionRow(
            rs.getLong("id"),
            rs.getString("action_type"),
            rs.getString("status"),
            rs.getString("channel"),
            dateTime(rs, "proposed_at"),
            dateTime(rs, "expires_at"),
            dateTime(rs, "decided_at"),
            dateTime(rs, "executed_at"),
            rs.getString("approved_by_name"));

    private final JdbcTemplate jdbc;

    public JdbcAuditQueryDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<AuditRow> search(AuditFilter f, int limit, int offset) {
        // A filter that is not set is a NULL with a type; each one is bound twice, for its test and its comparison.
        SqlParameterValue actorId = new SqlParameterValue(Types.BIGINT, f.actorId());
        SqlParameterValue action = new SqlParameterValue(Types.VARCHAR, f.action());
        SqlParameterValue entityType = new SqlParameterValue(Types.VARCHAR, f.entityType());
        SqlParameterValue entityId = new SqlParameterValue(Types.BIGINT, f.entityId());
        return jdbc.query(SEARCH, AUDIT_MAPPER,
                Timestamp.valueOf(f.start()), Timestamp.valueOf(f.endExclusive()),
                actorId, actorId,
                f.systemOnly(),
                action, action,
                entityType, entityType,
                entityId, entityId,
                f.securityOnly(),
                limit, offset);
    }

    @Override
    public List<ActorOption> actors(int limit) {
        return jdbc.query(ACTORS, ACTOR_MAPPER, limit);
    }

    @Override
    public List<String> actions(int limit) {
        return jdbc.query(ACTIONS, ACTION_MAPPER, limit);
    }

    @Override
    public Optional<TicketHeader> ticket(long ticketId) {
        List<TicketHeader> rows = jdbc.query(TICKET, TICKET_MAPPER, ticketId);
        return rows.stream().findFirst();
    }

    @Override
    public List<AuditRow> forTicket(long ticketId, int limit) {
        return jdbc.query(FOR_TICKET, AUDIT_MAPPER, ticketId, limit);
    }

    @Override
    public List<DecisionRow> decisions(long ticketId, int limit) {
        return jdbc.query(DECISIONS, DECISION_MAPPER, ticketId, limit);
    }

    @Override
    public List<EscalationRow> escalations(long ticketId, int limit) {
        return jdbc.query(ESCALATIONS, ESCALATION_MAPPER, ticketId, limit);
    }

    @Override
    public List<AiActionRow> aiActions(long ticketId, int limit) {
        return jdbc.query(AI_ACTIONS, AI_ACTION_MAPPER, ticketId, limit);
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
