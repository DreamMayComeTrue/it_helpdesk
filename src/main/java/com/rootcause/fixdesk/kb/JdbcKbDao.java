package com.rootcause.fixdesk.kb;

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
public class JdbcKbDao implements KbDao {

    /**
     * Natural language mode, never boolean mode: nothing in the text is an operator. The
     * text is the same bound parameter twice, once for the score and once for the filter.
     * In all three searches the snippet is one character longer than a preview shows
     * (KbSearchResult.SNIPPET_LENGTH + 1): the extra one says that the body goes on.
     */
    private static final String SEARCH = """
            SELECT a.id, a.title, LEFT(a.body, 201) AS snippet, c.name AS category_name, a.view_count,
                   MATCH(a.title, a.body) AGAINST (? IN NATURAL LANGUAGE MODE) AS score
            FROM kb_articles a JOIN categories c ON c.id = a.category_id
            WHERE a.published = TRUE AND MATCH(a.title, a.body) AGAINST (? IN NATURAL LANGUAGE MODE)
            ORDER BY score DESC, a.id DESC LIMIT ?
            """;

    /** The pattern arrives escaped with "!", so a "%" or "_" a person typed matches only itself. */
    private static final String SEARCH_LIKE = """
            SELECT a.id, a.title, LEFT(a.body, 201) AS snippet, c.name AS category_name, a.view_count
            FROM kb_articles a JOIN categories c ON c.id = a.category_id
            WHERE a.published = TRUE AND (a.title LIKE ? ESCAPE '!' OR a.body LIKE ? ESCAPE '!')
            ORDER BY a.title, a.id LIMIT ?
            """;

    private static final String LATEST = """
            SELECT a.id, a.title, LEFT(a.body, 201) AS snippet, c.name AS category_name, a.view_count
            FROM kb_articles a JOIN categories c ON c.id = a.category_id
            WHERE a.published = TRUE ORDER BY a.view_count DESC, a.id DESC LIMIT ?
            """;

    private static final String FIND_BY_ID = """
            SELECT a.id, a.title, a.body, a.category_id, c.name AS category_name, a.author_id, u.name AS author_name,
                   a.published, a.view_count, a.created_at, a.updated_at
            FROM kb_articles a JOIN categories c ON c.id = a.category_id JOIN users u ON u.id = a.author_id
            WHERE a.id = ?
            """;

    /** A draft is never counted, even when it was unpublished a moment ago. */
    private static final String INCREMENT_VIEWS =
            "UPDATE kb_articles SET view_count = view_count + 1 WHERE id = ? AND published = TRUE";

    private static final String LIST_ALL = """
            SELECT a.id, a.title, c.name AS category_name, u.name AS author_name, a.author_id, a.published,
                   a.view_count, COALESCE(a.updated_at, a.created_at) AS last_changed
            FROM kb_articles a JOIN categories c ON c.id = a.category_id JOIN users u ON u.id = a.author_id
            ORDER BY a.published, last_changed DESC, a.id DESC LIMIT ?
            """;

    private static final String LIST_BY_AUTHOR = """
            SELECT a.id, a.title, c.name AS category_name, u.name AS author_name, a.author_id, a.published,
                   a.view_count, COALESCE(a.updated_at, a.created_at) AS last_changed
            FROM kb_articles a JOIN categories c ON c.id = a.category_id JOIN users u ON u.id = a.author_id
            WHERE a.author_id = ?
            ORDER BY a.published, last_changed DESC, a.id DESC LIMIT ?
            """;

    /** Always a draft: the published flag is written here and never comes from a caller. */
    private static final String INSERT =
            "INSERT INTO kb_articles (title, body, category_id, author_id, published) VALUES (?, ?, ?, ?, FALSE)";

    private static final String UPDATE_BY_ADMIN =
            "UPDATE kb_articles SET title = ?, body = ?, category_id = ?, updated_at = ? WHERE id = ?";

    /** The author is part of the WHERE clause, so a technician can only ever change their own article. */
    private static final String UPDATE_BY_AUTHOR = """
            UPDATE kb_articles SET title = ?, body = ?, category_id = ?, published = FALSE, updated_at = ?
            WHERE id = ? AND author_id = ?
            """;

    /** Matches only an article in the other state, so the same click twice changes one row once. */
    private static final String SET_PUBLISHED =
            "UPDATE kb_articles SET published = ?, updated_at = ? WHERE id = ? AND published = ?";

    private static final RowMapper<KbSearchResult> RESULT_MAPPER = (rs, rowNum) -> new KbSearchResult(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("snippet"),
            rs.getString("category_name"),
            rs.getInt("view_count"));

    private static final RowMapper<KbArticle> ARTICLE_MAPPER = (rs, rowNum) -> new KbArticle(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("body"),
            rs.getLong("category_id"),
            rs.getString("category_name"),
            rs.getLong("author_id"),
            rs.getString("author_name"),
            rs.getBoolean("published"),
            rs.getInt("view_count"),
            dateTime(rs, "created_at"),
            dateTime(rs, "updated_at"));

    private static final RowMapper<KbManageRow> ROW_MAPPER = (rs, rowNum) -> new KbManageRow(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("category_name"),
            rs.getString("author_name"),
            rs.getLong("author_id"),
            rs.getBoolean("published"),
            rs.getInt("view_count"),
            dateTime(rs, "last_changed"));

    private final JdbcTemplate jdbc;

    public JdbcKbDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<KbSearchResult> search(String fulltext, int limit) {
        return jdbc.query(SEARCH, RESULT_MAPPER, fulltext, fulltext, limit);
    }

    @Override
    public List<KbSearchResult> searchLike(String pattern, int limit) {
        return jdbc.query(SEARCH_LIKE, RESULT_MAPPER, pattern, pattern, limit);
    }

    @Override
    public List<KbSearchResult> latest(int limit) {
        return jdbc.query(LATEST, RESULT_MAPPER, limit);
    }

    @Override
    public Optional<KbArticle> findById(long id) {
        List<KbArticle> rows = jdbc.query(FIND_BY_ID, ARTICLE_MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public void incrementViews(long id) {
        jdbc.update(INCREMENT_VIEWS, id);
    }

    @Override
    public List<KbManageRow> listAll(int limit) {
        return jdbc.query(LIST_ALL, ROW_MAPPER, limit);
    }

    @Override
    public List<KbManageRow> listByAuthor(long authorId, int limit) {
        return jdbc.query(LIST_BY_AUTHOR, ROW_MAPPER, authorId, limit);
    }

    @Override
    public long insert(String title, String body, long categoryId, long authorId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setString(2, body);
            ps.setLong(3, categoryId);
            ps.setLong(4, authorId);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("kb_articles insert returned no id");
        }
        return key.longValue();
    }

    @Override
    public int updateByAdmin(long id, String title, String body, long categoryId, LocalDateTime at) {
        return jdbc.update(UPDATE_BY_ADMIN, title, body, categoryId, Timestamp.valueOf(at), id);
    }

    @Override
    public int updateByAuthor(long id, long authorId, String title, String body, long categoryId,
                              LocalDateTime at) {
        return jdbc.update(UPDATE_BY_AUTHOR, title, body, categoryId, Timestamp.valueOf(at), id, authorId);
    }

    @Override
    public int setPublished(long id, boolean published, LocalDateTime at) {
        return jdbc.update(SET_PUBLISHED, published, Timestamp.valueOf(at), id, !published);
    }

    private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }
}
