package com.rootcause.fixdesk.comment;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCommentDao implements CommentDao {

    private static final String INSERT = "INSERT INTO comments (ticket_id, user_id, body) VALUES (?, ?, ?)";

    private static final String FIND_BY_TICKET = """
            SELECT c.id, c.body, c.created_at, u.name AS author_name, u.role AS author_role
            FROM comments c JOIN users u ON u.id = c.user_id
            WHERE c.ticket_id = ? ORDER BY c.created_at, c.id LIMIT ?
            """;

    private static final String COUNT_BY_USER_SINCE =
            "SELECT COUNT(*) FROM comments WHERE user_id = ? AND created_at >= ?";

    private static final RowMapper<CommentView> COMMENT_MAPPER = (rs, rowNum) -> {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new CommentView(
                rs.getLong("id"),
                rs.getString("author_name"),
                rs.getString("author_role"),
                rs.getString("body"),
                createdAt == null ? null : createdAt.toLocalDateTime());
    };

    private final JdbcTemplate jdbc;

    public JdbcCommentDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long insert(long ticketId, long userId, String body) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, ticketId);
            ps.setLong(2, userId);
            ps.setString(3, body);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("comments insert returned no id");
        }
        return key.longValue();
    }

    @Override
    public List<CommentView> findByTicket(long ticketId, int limit) {
        return jdbc.query(FIND_BY_TICKET, COMMENT_MAPPER, ticketId, limit);
    }

    @Override
    public int countByUserSince(long userId, LocalDateTime since) {
        Integer count = jdbc.queryForObject(COUNT_BY_USER_SINCE, Integer.class, userId, Timestamp.valueOf(since));
        return count == null ? 0 : count;
    }
}
