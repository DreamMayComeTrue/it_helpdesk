package com.rootcause.fixdesk.triage;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAiDecisionDao implements AiDecisionDao {

    /** ai_decisions.reason is VARCHAR(200) and ai_decisions.model is VARCHAR(60). */
    static final int REASON_MAX = 200;
    static final int MODEL_MAX = 60;

    private static final String INSERT = """
            INSERT INTO ai_decisions (ticket_id, priority, score, reason, danger_now, sole_access_lost, source, model)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String FIND_BY_TICKET = """
            SELECT id, priority, score, reason, danger_now, sole_access_lost, source, model, created_at
            FROM ai_decisions WHERE ticket_id = ? ORDER BY id DESC LIMIT ?
            """;

    private static final RowMapper<AiDecision> MAPPER = (rs, rowNum) -> new AiDecision(
            rs.getLong("id"),
            rs.getString("priority"),
            rs.getInt("score"),
            rs.getString("reason"),
            nullableBoolean(rs, "danger_now"),
            nullableBoolean(rs, "sole_access_lost"),
            rs.getString("source"),
            rs.getString("model"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private final JdbcTemplate jdbc;

    public JdbcAiDecisionDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(long ticketId, String priority, int score, String reason, Boolean dangerNow,
                       Boolean soleAccessLost, String source, String model) {
        // The column is NOT NULL: a missing reason is stored as an empty one.
        jdbc.update(INSERT, ticketId, priority, score, cut(reason == null ? "" : reason, REASON_MAX), dangerNow,
                soleAccessLost, source, cut(model, MODEL_MAX));
    }

    @Override
    public List<AiDecision> findByTicket(long ticketId, int limit) {
        return jdbc.query(FIND_BY_TICKET, MAPPER, ticketId, limit);
    }

    /** At most {@code max} characters as the database counts them, never half of a character pair. */
    static String cut(String value, int max) {
        if (value == null || value.codePointCount(0, value.length()) <= max) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, max));
    }

    private static Boolean nullableBoolean(ResultSet rs, String column) throws SQLException {
        boolean value = rs.getBoolean(column);
        return rs.wasNull() ? null : value;
    }
}
