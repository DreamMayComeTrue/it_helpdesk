package com.rootcause.fixdesk.ticket;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcLocationDao implements LocationDao {

    private static final String FIND_ALL = """
            SELECT id, name, building, is_critical, critical_note, hidden
            FROM locations ORDER BY building, name
            """;

    private static final String FIND_VISIBLE = """
            SELECT id, name, building, is_critical, critical_note, hidden
            FROM locations WHERE hidden = FALSE ORDER BY building, name
            """;

    private static final String FIND_BY_ID = """
            SELECT id, name, building, is_critical, critical_note, hidden
            FROM locations WHERE id = ?
            """;

    private static final String IS_VISIBLE = "SELECT COUNT(*) FROM locations WHERE id = ? AND hidden = FALSE";

    private static final String INSERT =
            "INSERT INTO locations (name, building, is_critical, critical_note, hidden) VALUES (?, ?, ?, ?, ?)";

    private static final String UPDATE = """
            UPDATE locations SET name = ?, building = ?, is_critical = ?, critical_note = ?, hidden = ?
            WHERE id = ?
            """;

    private static final RowMapper<Location> MAPPER = (rs, rowNum) -> new Location(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("building"),
            rs.getBoolean("is_critical"),
            rs.getString("critical_note"),
            rs.getBoolean("hidden"));

    private final JdbcTemplate jdbc;

    public JdbcLocationDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Location> findAll() {
        return jdbc.query(FIND_ALL, MAPPER);
    }

    @Override
    public List<Location> findVisible() {
        return jdbc.query(FIND_VISIBLE, MAPPER);
    }

    @Override
    public Optional<Location> findById(long id) {
        List<Location> rows = jdbc.query(FIND_BY_ID, MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean isVisible(long id) {
        Integer count = jdbc.queryForObject(IS_VISIBLE, Integer.class, id);
        return count != null && count > 0;
    }

    @Override
    public long insert(String name, String building, boolean critical, String criticalNote, boolean hidden) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setString(2, building);
            ps.setBoolean(3, critical);
            // setString with null stores NULL: a location that is not critical has no note.
            ps.setString(4, criticalNote);
            ps.setBoolean(5, hidden);
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("locations insert returned no id");
        }
        return key.longValue();
    }

    @Override
    public int update(long id, String name, String building, boolean critical, String criticalNote, boolean hidden) {
        return jdbc.update(UPDATE, name, building, critical, criticalNote, hidden, id);
    }
}
