package com.rootcause.fixdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.user.JdbcUserDao;
import com.rootcause.fixdesk.user.StaffDuty;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Answers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

/**
 * No database is needed here. Each DAO method runs against a mocked JdbcTemplate and
 * the test looks at what it sent: the number of "?" must equal the number of
 * arguments, the arguments must be in the order of the "?", the guards must be in
 * the SQL, and every column a row mapper reads must be in the SELECT list.
 * SQL syntax itself is only proven by running against MySQL.
 */
class JdbcDaoArgumentsTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcTicketDao tickets = new JdbcTicketDao(jdbc);
    private final JdbcLocationDao locations = new JdbcLocationDao(jdbc);
    private final JdbcCategoryDao categories = new JdbcCategoryDao(jdbc);
    private final JdbcUserDao users = new JdbcUserDao(jdbc);

    /** What one DAO call handed to JdbcTemplate. */
    private record Sent(String sql, Object[] args, RowMapper<?> mapper) {

        Sent {
            assertThat(placeholders(sql)).as("placeholders in: " + sql).isEqualTo(args.length);
        }
    }

    private static int placeholders(String sql) {
        return (int) sql.chars().filter(c -> c == '?').count();
    }

    // ---- what was sent ----

    private Sent query() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<RowMapper<Object>> mapper = mapperCaptor();
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(sql.capture(), mapper.capture(), args.capture());
        return new Sent(sql.getValue(), args.getValue(), mapper.getValue());
    }

    private Sent queryWithoutArguments() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<RowMapper<Object>> mapper = mapperCaptor();
        verify(jdbc).query(sql.capture(), mapper.capture());
        return new Sent(sql.getValue(), new Object[0], mapper.getValue());
    }

    private Sent count() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForObject(sql.capture(), eq(Integer.class), args.capture());
        return new Sent(sql.getValue(), args.getValue(), null);
    }

    private Sent update() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(sql.capture(), args.capture());
        return new Sent(sql.getValue(), args.getValue(), null);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<RowMapper<Object>> mapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(RowMapper.class);
    }

    /**
     * Runs the row mapper on an empty row and checks that every column label it asks
     * for is in the SELECT list, so a renamed or forgotten column fails here.
     */
    private static void mapperReadsOnlySelectedColumns(Sent sent) throws SQLException {
        List<String> labels = new ArrayList<>();
        ResultSet row = mock(ResultSet.class, invocation -> {
            if (invocation.getArguments().length == 1 && invocation.getArgument(0) instanceof String label) {
                labels.add(label);
            }
            if (invocation.getMethod().getReturnType() == Timestamp.class) {
                return Timestamp.valueOf("2026-12-01 09:00:00");
            }
            if (invocation.getMethod().getReturnType() == String.class && invocation.getArguments().length == 1
                    && "role".equals(invocation.getArgument(0))) {
                // The user mappers turn this column into the Role enum, so it needs a real value.
                return "TECHNICIAN";
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });

        sent.mapper().mapRow(row, 0);

        String selectList = sent.sql().substring(0, sent.sql().indexOf("FROM"));
        assertThat(labels).isNotEmpty();
        for (String label : labels) {
            assertThat(selectList).as("SELECT list has " + label).containsPattern("\\b" + label + "\\b");
        }
    }

    // ---- JdbcTicketDao ----

    @Test
    void ticketFindByIdSendsTheIdAndReadsOnlySelectedColumns() throws SQLException {
        tickets.findById(7);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql()).contains("WHERE t.id = ?").contains("LEFT JOIN users a ON a.id = t.assignee_id");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void ticketFindByReporterFiltersOnTheReporterNewestFirst() throws SQLException {
        tickets.findByReporter(10);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(10L);
        assertThat(sent.sql()).contains("WHERE t.reporter_id = ?").contains("ORDER BY t.created_at DESC, t.id DESC");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void ticketInsertSetsSevenValuesInColumnOrderAndWritesOpenAndPendingAsLiterals() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString(), anyInt())).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, PreparedStatementCreator.class).createPreparedStatement(connection);
            invocation.getArgument(1, KeyHolder.class).getKeyList().add(Map.of("GENERATED_KEY", 42L));
            return 1;
        });

        long id = tickets.insert(new NewTicket("Title here", "Description here", 2, 4, 10, true, false));

        assertThat(id).isEqualTo(42L);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture(), eq(Statement.RETURN_GENERATED_KEYS));
        assertThat(placeholders(sql.getValue())).isEqualTo(7);
        assertThat(sql.getValue())
                .containsSubsequence("title", "description", "category_id", "location_id", "reporter_id",
                        "status", "priority", "form_in_danger", "form_has_alternative")
                .contains("VALUES (?, ?, ?, ?, ?, 'OPEN', 'PENDING', ?, ?)");
        verify(statement).setString(1, "Title here");
        verify(statement).setString(2, "Description here");
        verify(statement).setLong(3, 2L);
        verify(statement).setLong(4, 4L);
        verify(statement).setLong(5, 10L);
        verify(statement).setBoolean(6, true);
        verify(statement).setBoolean(7, false);
        verifyNoMoreInteractions(statement);
    }

    @Test
    void statusHistoryInsertSendsTicketFromToActorNote() {
        tickets.insertStatusHistory(42, null, "OPEN", 10, null);

        Sent created = update();
        assertThat(created.args()).containsExactly(42L, null, "OPEN", 10L, null);
        assertThat(created.sql()).contains("INSERT INTO ticket_status_history")
                .containsSubsequence("ticket_id", "from_status", "to_status", "changed_by", "note");
    }

    @Test
    void ownerUpdateIsGuardedByReporterAndOpenStatus() {
        tickets.updateByOwnerWhileOpen(7, 10, "New title", "New description", 3, 5);

        Sent sent = update();
        // The four new values in SET order, then the id and the reporter for the WHERE clause.
        assertThat(sent.args()).containsExactly("New title", "New description", 3L, 5L, 7L, 10L);
        assertThat(sent.sql())
                .contains("SET title = ?, description = ?, category_id = ?, location_id = ?")
                .contains("WHERE id = ? AND reporter_id = ? AND status = 'OPEN'");
    }

    @Test
    void ownerCancelIsGuardedByReporterAndTheExpectedStatus() {
        tickets.cancelByOwner(7, 10, "IN_PROGRESS");

        Sent sent = update();
        assertThat(sent.args()).containsExactly(7L, 10L, "IN_PROGRESS");
        assertThat(sent.sql())
                .contains("SET status = 'CANCELLED'")
                .contains("WHERE id = ? AND reporter_id = ? AND status = ?")
                .doesNotContain("closed_at");
    }

    @Test
    void nothingInTheUserAndTicketPackagesEverDeletesARow() throws IOException {
        Path base = Path.of("src/main/java/com/rootcause/fixdesk");
        for (String module : List.of("user", "ticket")) {
            try (Stream<Path> files = Files.walk(base.resolve(module))) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    assertThat(Files.readString(file).toUpperCase(Locale.ROOT))
                            .as(file.toString()).doesNotContain("DELETE FROM");
                }
            }
        }
    }

    // ---- JdbcCategoryDao ----

    @Test
    void categoryFindAllTakesNoArguments() throws SQLException {
        categories.findAll();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains("FROM categories").contains("ORDER BY name");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void categoryExistsSendsTheId() {
        assertThat(categories.exists(3)).as("a mock that counts nothing").isFalse();

        Sent sent = count();
        assertThat(sent.args()).containsExactly(3L);
        assertThat(sent.sql()).contains("FROM categories WHERE id = ?");
    }

    // ---- JdbcLocationDao ----

    @Test
    void locationFindAllIncludesHiddenOnes() throws SQLException {
        locations.findAll();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains("FROM locations").doesNotContain("WHERE");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void locationFindVisibleLeavesHiddenOnesOut() throws SQLException {
        locations.findVisible();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains("WHERE hidden = FALSE");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void locationFindByIdSendsTheId() throws SQLException {
        locations.findById(4);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(4L);
        assertThat(sent.sql()).contains("WHERE id = ?");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void locationIsVisibleSendsTheIdAndRequiresNotHidden() {
        assertThat(locations.isVisible(4)).as("a mock that counts nothing").isFalse();

        Sent sent = count();
        assertThat(sent.args()).containsExactly(4L);
        assertThat(sent.sql()).contains("WHERE id = ? AND hidden = FALSE");
    }

    @Test
    void locationInsertSetsFiveValuesInColumnOrder() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString(), anyInt())).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, PreparedStatementCreator.class).createPreparedStatement(connection);
            invocation.getArgument(1, KeyHolder.class).getKeyList().add(Map.of("GENERATED_KEY", 12L));
            return 1;
        });

        long id = locations.insert("Block C lift", "Block C", true, "only way up", false);

        assertThat(id).isEqualTo(12L);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture(), eq(Statement.RETURN_GENERATED_KEYS));
        assertThat(placeholders(sql.getValue())).isEqualTo(5);
        assertThat(sql.getValue()).startsWith("INSERT INTO locations")
                .containsSubsequence("name", "building", "is_critical", "critical_note", "hidden", "VALUES");
        verify(statement).setString(1, "Block C lift");
        verify(statement).setString(2, "Block C");
        verify(statement).setBoolean(3, true);
        verify(statement).setString(4, "only way up");
        verify(statement).setBoolean(5, false);
        verifyNoMoreInteractions(statement);
    }

    @Test
    void locationUpdateSendsTheFiveValuesThenTheId() {
        locations.update(7, "Block A lift", "Block A", false, null, true);

        Sent sent = update();
        assertThat(sent.args()).containsExactly("Block A lift", "Block A", false, null, true, 7L);
        assertThat(sent.sql())
                .contains("SET name = ?, building = ?, is_critical = ?, critical_note = ?, hidden = ?")
                .contains("WHERE id = ?");
    }

    // ---- JdbcUserDao (the methods Module 1 added) ----

    @Test
    void userFindProfileSendsTheIdAndNeverSelectsAHash() throws SQLException {
        users.findProfile(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).contains("(voice_pin_hash IS NOT NULL) AS has_pin").contains("WHERE id = ?")
                .doesNotContain("password_hash");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void userUpdatePasswordHashSendsTheHashThenTheId() {
        users.updatePasswordHash(20, "new-hash");

        Sent sent = update();
        assertThat(sent.args()).containsExactly("new-hash", 20L);
        assertThat(sent.sql()).contains("SET password_hash = ? WHERE id = ?");
    }

    @Test
    void userUpdateVoicePinHashSendsTheHashThenTheIdAndNullRemovesThePin() {
        users.updateVoicePinHash(20, "pin-hash");
        users.updateVoicePinHash(21, null);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, times(2)).update(sql.capture(), args.capture());
        assertThat(sql.getAllValues()).containsOnly("UPDATE users SET voice_pin_hash = ? WHERE id = ?");
        assertThat(args.getAllValues().get(0)).containsExactly("pin-hash", 20L);
        assertThat(args.getAllValues().get(1)).containsExactly(null, 21L);
    }

    @Test
    void userFindAllTakesNoArgumentsAndListsAdminsFirst() throws SQLException {
        users.findAll();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains("FROM users")
                .contains("ORDER BY FIELD(role, 'ADMIN', 'TECHNICIAN', 'USER'), name").doesNotContain("WHERE");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void userExistsByEmailForOtherUserSendsTheEmailThenTheIdToLeaveOut() {
        assertThat(users.existsByEmailForOtherUser("aina@utm.my", 20)).as("a mock that counts nothing").isFalse();

        Sent sent = count();
        assertThat(sent.args()).containsExactly("aina@utm.my", 20L);
        assertThat(sent.sql()).contains("WHERE email = ? AND id <> ?");
    }

    @Test
    void userUpdateNameEmailRoleSendsTheThreeValuesThenTheId() {
        users.updateNameEmailRole(20, "Farid Hassan", "farid@utm.my", Role.ADMIN);

        Sent sent = update();
        assertThat(sent.args()).containsExactly("Farid Hassan", "farid@utm.my", "ADMIN", 20L);
        assertThat(sent.sql()).contains("SET name = ?, email = ?, role = ? WHERE id = ?")
                .doesNotContain("active").doesNotContain("password_hash");
    }

    @Test
    void userClearStaffFieldsRemovesThePinAndGoesOffDuty() {
        users.clearStaffFields(20);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).contains("voice_pin_hash = NULL").contains("duty_status = 'OFF_DUTY'")
                .contains("duty_updated_at = NOW()").contains("WHERE id = ?");
    }

    @Test
    void userDeactivateAlsoGoesOffDutyAndNeverDeletes() {
        users.deactivate(20);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).startsWith("UPDATE users SET active = FALSE").contains("duty_status = 'OFF_DUTY'")
                .contains("WHERE id = ?");
    }

    @Test
    void userReactivateOnlySetsTheActiveFlag() {
        users.reactivate(20);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).isEqualTo("UPDATE users SET active = TRUE WHERE id = ?");
    }

    @Test
    void userLockActiveAdminIdsLocksTheRowsItCounts() throws SQLException {
        users.lockActiveAdminIds();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains("WHERE role = 'ADMIN' AND active = TRUE").endsWith("FOR UPDATE");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void userLockByIdLocksTheOneRowOfThatUser() throws SQLException {
        users.lockById(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).isEqualTo("SELECT id FROM users WHERE id = ? FOR UPDATE");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void userFindDutySendsTheId() throws SQLException {
        users.findDuty(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).contains("WHERE id = ?").doesNotContain("hash");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void userFindActiveStaffDutyListsOnlyActiveTechniciansAndAdmins() throws SQLException {
        users.findActiveStaffDuty();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains("WHERE role IN ('TECHNICIAN', 'ADMIN') AND active = TRUE")
                .contains("ORDER BY name").doesNotContain("hash");
        mapperReadsOnlySelectedColumns(sent);
    }

    @Test
    void aDutyStatusThatWasNeverSetHasNoTime() throws SQLException {
        users.findDuty(20);
        ResultSet row = mock(ResultSet.class);
        when(row.getString("role")).thenReturn("ADMIN");

        Object mapped = query().mapper().mapRow(row, 0);

        assertThat(mapped).isEqualTo(new StaffDuty(0, null, Role.ADMIN, null, null));
    }

    @Test
    void userUpdateDutyStatusIsGuardedToActiveStaff() {
        users.updateDutyStatus(20, "ON_LEAVE");

        Sent sent = update();
        assertThat(sent.args()).containsExactly("ON_LEAVE", 20L);
        assertThat(sent.sql()).contains("SET duty_status = ?, duty_updated_at = NOW()")
                .contains("WHERE id = ? AND role IN ('TECHNICIAN', 'ADMIN') AND active = TRUE");
    }

    @Test
    void userUpdateDutyStatusIfCurrentSendsNextIdExpectedAndIsGuardedOnTheCurrentStatus() {
        users.updateDutyStatusIfCurrent(20, "ON_DUTY", "BUSY");

        Sent sent = update();
        // The new status for SET, then the id and the status it must still have for the WHERE clause.
        assertThat(sent.args()).containsExactly("BUSY", 20L, "ON_DUTY");
        assertThat(sent.sql()).contains("SET duty_status = ?, duty_updated_at = NOW()")
                .contains("WHERE id = ? AND duty_status = ? AND role IN ('TECHNICIAN','ADMIN') AND active = TRUE");
    }
}
