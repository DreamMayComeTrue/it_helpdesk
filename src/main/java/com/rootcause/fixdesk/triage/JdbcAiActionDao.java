package com.rootcause.fixdesk.triage;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAiActionDao implements AiActionDao {

    private static final String FIND_RECENT = """
            SELECT a.id, a.ticket_id, a.action_type, a.status, a.channel, a.proposed_at, a.expires_at,
                   a.decided_at, a.executed_at, u.name AS approved_by_name,
                   t.reporter_id, t.assignee_id, t.status AS ticket_status
            FROM ai_actions a JOIN tickets t ON t.id = a.ticket_id LEFT JOIN users u ON u.id = a.approved_by
            ORDER BY a.proposed_at DESC, a.id DESC LIMIT ?
            """;

    private static final RowMapper<AiActionRecord> MAPPER = (rs, rowNum) -> new AiActionRecord(
            rs.getLong("id"),
            rs.getLong("ticket_id"),
            rs.getString("action_type"),
            rs.getString("status"),
            rs.getString("channel"),
            dateTime(rs, "proposed_at"),
            dateTime(rs, "expires_at"),
            dateTime(rs, "decided_at"),
            dateTime(rs, "executed_at"),
            rs.getString("approved_by_name"),
            rs.getLong("reporter_id"),
            nullableLong(rs, "assignee_id"),
            rs.getString("ticket_status"));

    private final JdbcTemplate jdbc;

    public JdbcAiActionDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<AiActionRecord> findRecent(int limit) {
        return jdbc.query(FIND_RECENT, MAPPER, limit);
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
