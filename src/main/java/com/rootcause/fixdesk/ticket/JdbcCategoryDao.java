package com.rootcause.fixdesk.ticket;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCategoryDao implements CategoryDao {

    private static final String FIND_ALL = "SELECT id, name FROM categories ORDER BY name";

    private static final String EXISTS = "SELECT COUNT(*) FROM categories WHERE id = ?";

    private static final RowMapper<Category> MAPPER = (rs, rowNum) -> new Category(
            rs.getLong("id"),
            rs.getString("name"));

    private final JdbcTemplate jdbc;

    public JdbcCategoryDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Category> findAll() {
        return jdbc.query(FIND_ALL, MAPPER);
    }

    @Override
    public boolean exists(long id) {
        Integer count = jdbc.queryForObject(EXISTS, Integer.class, id);
        return count != null && count > 0;
    }
}
