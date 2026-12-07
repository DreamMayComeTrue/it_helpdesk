package com.rootcause.fixdesk.workflow;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcStatusHistoryDao implements StatusHistoryDao {

    private static final String FIND_BY_TICKET = """
            SELECT h.id, h.from_status, h.to_status, h.note, h.changed_at, u.name AS changed_by_name
            FROM ticket_status_history h JOIN users u ON u.id = h.changed_by
            WHERE h.ticket_id = ? ORDER BY h.changed_at, h.id
            """;

    private static final RowMapper<StatusHistoryEntry> MAPPER = (rs, rowNum) -> new StatusHistoryEntry(
            rs.getString("from_status"),
            rs.getString("to_status"),
            rs.getString("changed_by_name"),
            rs.getString("note"),
            rs.getTimestamp("changed_at").toLocalDateTime());

    private final JdbcTemplate jdbc;

    public JdbcStatusHistoryDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<StatusHistoryEntry> findByTicket(long ticketId) {
        return jdbc.query(FIND_BY_TICKET, MAPPER, ticketId);
    }
}
