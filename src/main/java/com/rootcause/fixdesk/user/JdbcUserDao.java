package com.rootcause.fixdesk.user;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.Role;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUserDao implements UserDao {

    private static final String COLUMNS =
            "id, name, email, password_hash, role, active, duty_status, created_at";

    private static final RowMapper<User> MAPPER = (rs, rowNum) -> new User(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("email"),
            rs.getString("password_hash"),
            Role.valueOf(rs.getString("role")),
            rs.getBoolean("active"),
            rs.getString("duty_status"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private static final String FIND_PROFILE = """
            SELECT id, name, email, role, duty_status, (voice_pin_hash IS NOT NULL) AS has_pin, created_at
            FROM users WHERE id = ?
            """;

    private static final String UPDATE_PASSWORD_HASH = "UPDATE users SET password_hash = ? WHERE id = ?";

    private static final String UPDATE_VOICE_PIN_HASH = "UPDATE users SET voice_pin_hash = ? WHERE id = ?";

    private static final String FIND_ALL =
            "SELECT " + COLUMNS + " FROM users ORDER BY FIELD(role, 'ADMIN', 'TECHNICIAN', 'USER'), name";

    private static final String EXISTS_BY_EMAIL_FOR_OTHER_USER =
            "SELECT COUNT(*) FROM users WHERE email = ? AND id <> ?";

    private static final String UPDATE_NAME_EMAIL_ROLE =
            "UPDATE users SET name = ?, email = ?, role = ? WHERE id = ?";

    private static final String CLEAR_STAFF_FIELDS = """
            UPDATE users SET voice_pin_hash = NULL, duty_status = 'OFF_DUTY', duty_updated_at = NOW()
            WHERE id = ?
            """;

    private static final String DEACTIVATE = """
            UPDATE users SET active = FALSE, duty_status = 'OFF_DUTY', duty_updated_at = NOW()
            WHERE id = ?
            """;

    private static final String REACTIVATE = "UPDATE users SET active = TRUE WHERE id = ?";

    /** FOR UPDATE locks the rows it reads until the surrounding transaction ends. */
    private static final String LOCK_ACTIVE_ADMIN_IDS =
            "SELECT id FROM users WHERE role = 'ADMIN' AND active = TRUE FOR UPDATE";

    /** One row by its primary key, locked the same way. */
    private static final String LOCK_BY_ID = "SELECT id FROM users WHERE id = ? FOR UPDATE";

    private static final String FIND_DUTY =
            "SELECT id, name, role, duty_status, duty_updated_at FROM users WHERE id = ?";

    private static final String FIND_ACTIVE_STAFF_DUTY = """
            SELECT id, name, role, duty_status, duty_updated_at FROM users
            WHERE role IN ('TECHNICIAN', 'ADMIN') AND active = TRUE ORDER BY name
            """;

    /** Guarded: a user or a deactivated account never gets a duty status. */
    private static final String UPDATE_DUTY_STATUS = """
            UPDATE users SET duty_status = ?, duty_updated_at = NOW()
            WHERE id = ? AND role IN ('TECHNICIAN', 'ADMIN') AND active = TRUE
            """;

    /** Guarded on the current status as well: a status that changed in the meantime is left alone. */
    private static final String UPDATE_DUTY_STATUS_IF_CURRENT = """
            UPDATE users SET duty_status = ?, duty_updated_at = NOW()
            WHERE id = ? AND duty_status = ? AND role IN ('TECHNICIAN','ADMIN') AND active = TRUE
            """;

    private static final RowMapper<StaffDuty> DUTY_MAPPER = (rs, rowNum) -> {
        Timestamp updatedAt = rs.getTimestamp("duty_updated_at");
        return new StaffDuty(
                rs.getLong("id"),
                rs.getString("name"),
                Role.valueOf(rs.getString("role")),
                rs.getString("duty_status"),
                updatedAt == null ? null : updatedAt.toLocalDateTime());
    };

    /** The hash itself is never selected: the page only needs to know whether a PIN exists. */
    private static final RowMapper<ProfileView> PROFILE_MAPPER = (rs, rowNum) -> new ProfileView(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("email"),
            Role.valueOf(rs.getString("role")),
            rs.getString("duty_status"),
            rs.getBoolean("has_pin"),
            rs.getTimestamp("created_at").toLocalDateTime());

    private final JdbcTemplate jdbc;

    public JdbcUserDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<User> findByEmail(String email) {
        List<User> rows = jdbc.query("SELECT " + COLUMNS + " FROM users WHERE email = ?", MAPPER, email);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<User> findById(long id) {
        List<User> rows = jdbc.query("SELECT " + COLUMNS + " FROM users WHERE id = ?", MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByEmail(String email) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
        return count != null && count > 0;
    }

    @Override
    public boolean isActive(long id) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE id = ? AND active = TRUE", Integer.class, id);
        return count != null && count > 0;
    }

    @Override
    public long insert(String name, String email, String passwordHash, Role role) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setString(2, email);
            ps.setString(3, passwordHash);
            ps.setString(4, role.name());
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("users insert returned no id");
        }
        return key.longValue();
    }

    // ---- profile ----

    @Override
    public Optional<ProfileView> findProfile(long id) {
        List<ProfileView> rows = jdbc.query(FIND_PROFILE, PROFILE_MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public int updatePasswordHash(long id, String hash) {
        return jdbc.update(UPDATE_PASSWORD_HASH, hash, id);
    }

    @Override
    public int updateVoicePinHash(long id, String hashOrNull) {
        // A null argument is sent as SQL NULL, which removes the PIN.
        return jdbc.update(UPDATE_VOICE_PIN_HASH, hashOrNull, id);
    }

    // ---- admin user management ----

    @Override
    public List<User> findAll() {
        return jdbc.query(FIND_ALL, MAPPER);
    }

    @Override
    public boolean existsByEmailForOtherUser(String email, long id) {
        Integer count = jdbc.queryForObject(EXISTS_BY_EMAIL_FOR_OTHER_USER, Integer.class, email, id);
        return count != null && count > 0;
    }

    @Override
    public int updateNameEmailRole(long id, String name, String email, Role role) {
        return jdbc.update(UPDATE_NAME_EMAIL_ROLE, name, email, role.name(), id);
    }

    @Override
    public int clearStaffFields(long id) {
        return jdbc.update(CLEAR_STAFF_FIELDS, id);
    }

    @Override
    public int deactivate(long id) {
        return jdbc.update(DEACTIVATE, id);
    }

    @Override
    public int reactivate(long id) {
        return jdbc.update(REACTIVATE, id);
    }

    @Override
    public List<Long> lockActiveAdminIds() {
        return jdbc.query(LOCK_ACTIVE_ADMIN_IDS, (rs, rowNum) -> rs.getLong("id"));
    }

    @Override
    public void lockById(long id) {
        jdbc.query(LOCK_BY_ID, (rs, rowNum) -> rs.getLong("id"), id);
    }

    // ---- duty status ----

    @Override
    public Optional<StaffDuty> findDuty(long id) {
        List<StaffDuty> rows = jdbc.query(FIND_DUTY, DUTY_MAPPER, id);
        return rows.stream().findFirst();
    }

    @Override
    public List<StaffDuty> findActiveStaffDuty() {
        return jdbc.query(FIND_ACTIVE_STAFF_DUTY, DUTY_MAPPER);
    }

    @Override
    public int updateDutyStatus(long id, String status) {
        return jdbc.update(UPDATE_DUTY_STATUS, status, id);
    }

    @Override
    public int updateDutyStatusIfCurrent(long id, String expected, String next) {
        return jdbc.update(UPDATE_DUTY_STATUS_IF_CURRENT, next, id, expected);
    }
}
