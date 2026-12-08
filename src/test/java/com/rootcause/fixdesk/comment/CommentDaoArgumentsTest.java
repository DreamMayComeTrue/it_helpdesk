package com.rootcause.fixdesk.comment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

/**
 * No database is needed here. Each DAO method of Module 5 runs against a mocked
 * JdbcTemplate and the test looks at what it sent: the number of "?" must equal the
 * number of arguments, the arguments must be in the order of the "?", the guards
 * must be in the SQL, and every column a row mapper reads must be in the SELECT
 * list. SQL syntax itself is only proven by running against MySQL.
 */
class CommentDaoArgumentsTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 1, 10, 30);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcCommentDao comments = new JdbcCommentDao(jdbc);
    private final JdbcNotificationDao notifications = new JdbcNotificationDao(jdbc);
    private final JdbcEscalationDao escalations = new JdbcEscalationDao(jdbc);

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

    private Sent count(Class<?> type) {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForObject(sql.capture(), eq(type), args.capture());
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
     *
     * @param from where the SELECT list ends, for example "FROM comments c"
     */
    private static Object mapperReadsOnlySelectedColumns(Sent sent, String from) throws SQLException {
        List<String> labels = new ArrayList<>();
        ResultSet row = mock(ResultSet.class, invocation -> {
            if (invocation.getArguments().length == 1 && invocation.getArgument(0) instanceof String label) {
                labels.add(label);
            }
            if (invocation.getMethod().getReturnType() == Timestamp.class) {
                return Timestamp.valueOf("2026-12-01 09:00:00");
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });

        Object mapped = sent.mapper().mapRow(row, 0);

        assertThat(sent.sql()).contains(from);
        String selectList = sent.sql().substring(0, sent.sql().lastIndexOf(from));
        assertThat(labels).isNotEmpty();
        for (String label : labels) {
            assertThat(selectList).as("SELECT list has " + label).containsPattern("\\b" + label + "\\b");
        }
        return mapped;
    }

    private PreparedStatement insertGoesTo(Connection connection, long newId) throws SQLException {
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString(), anyInt())).thenReturn(statement);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, PreparedStatementCreator.class).createPreparedStatement(connection);
            invocation.getArgument(1, KeyHolder.class).getKeyList().add(Map.of("GENERATED_KEY", newId));
            return 1;
        });
        return statement;
    }

    private static String preparedSql(Connection connection) throws SQLException {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture(), eq(Statement.RETURN_GENERATED_KEYS));
        return sql.getValue();
    }

    // ---- JdbcCommentDao ----

    @Test
    void commentInsertSetsTheTicketTheAuthorAndTheTextAndReturnsTheNewId() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 31L);

        long id = comments.insert(7, 10, "It is still dark.");

        assertThat(id).isEqualTo(31L);
        String sql = preparedSql(connection);
        assertThat(sql).isEqualTo("INSERT INTO comments (ticket_id, user_id, body) VALUES (?, ?, ?)");
        assertThat(placeholders(sql)).isEqualTo(3);
        verify(statement).setLong(1, 7L);
        verify(statement).setLong(2, 10L);
        verify(statement).setString(3, "It is still dark.");
        verifyNoMoreInteractions(statement);
    }

    @Test
    void commentTextIsOnlyEverABoundParameter() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 32L);
        String hostile = "'); DROP TABLE comments; --";

        comments.insert(7, 10, hostile);

        assertThat(preparedSql(connection)).doesNotContain("DROP").doesNotContain(hostile);
        verify(statement).setString(3, hostile);
    }

    @Test
    void theThreadIsReadForOneTicketOldestFirstWithALimit() throws SQLException {
        comments.findByTicket(7, 200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L, 200);
        assertThat(sent.sql()).contains("JOIN users u ON u.id = c.user_id").contains("WHERE c.ticket_id = ?")
                .contains("ORDER BY c.created_at, c.id LIMIT ?");
        Object mapped = mapperReadsOnlySelectedColumns(sent, "FROM comments c");
        assertThat(mapped).isInstanceOf(CommentView.class);
        assertThat(((CommentView) mapped).createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    @Test
    void theRateCountIsForOnePersonSinceAMoment() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(4);

        int found = comments.countByUserSince(10, AT);

        assertThat(found).isEqualTo(4);
        Sent sent = count(Integer.class);
        assertThat(sent.args()).containsExactly(10L, Timestamp.valueOf(AT));
        assertThat(sent.sql()).isEqualTo("SELECT COUNT(*) FROM comments WHERE user_id = ? AND created_at >= ?");
    }

    @Test
    void aCountThatComesBackEmptyIsZero() {
        assertThat(comments.countByUserSince(10, AT)).isZero();
        assertThat(notifications.countUnread(10)).isZero();
    }

    // ---- JdbcNotificationDao: every statement names the owner ----

    @Test
    void notificationInsertSendsTheOwnerTheTicketAndTheMessage() {
        notifications.insert(20, 7L, "Ticket #7 was assigned to you.");

        Sent sent = update();
        assertThat(sent.args()).containsExactly(20L, 7L, "Ticket #7 was assigned to you.");
        assertThat(sent.sql()).isEqualTo("INSERT INTO notifications (user_id, ticket_id, message) VALUES (?, ?, ?)");
    }

    @Test
    void aNotificationWithoutATicketStoresNull() {
        notifications.insert(20, null, "Welcome.");

        assertThat(update().args()).containsExactly(20L, null, "Welcome.");
    }

    @Test
    void theListIsReadForOneOwnerNewestFirstWithALimit() throws SQLException {
        notifications.findByUser(10, 50);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(10L, 50);
        assertThat(sent.sql()).contains("WHERE user_id = ?").contains("ORDER BY created_at DESC, id DESC LIMIT ?");
        assertThat(mapperReadsOnlySelectedColumns(sent, "FROM notifications")).isInstanceOf(NotificationView.class);
    }

    @Test
    void markReadMatchesOnlyARowOfThatOwner() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        int rows = notifications.markRead(5, 10);

        assertThat(rows).isEqualTo(1);
        Sent sent = update();
        // The notification, then its owner.
        assertThat(sent.args()).containsExactly(5L, 10L);
        assertThat(sent.sql()).isEqualTo("UPDATE notifications SET is_read = TRUE WHERE id = ? AND user_id = ?");
    }

    @Test
    void markAllReadChangesOnlyTheUnreadRowsOfThatOwner() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(3);

        int rows = notifications.markAllRead(10);

        assertThat(rows).isEqualTo(3);
        Sent sent = update();
        assertThat(sent.args()).containsExactly(10L);
        assertThat(sent.sql())
                .isEqualTo("UPDATE notifications SET is_read = TRUE WHERE user_id = ? AND is_read = FALSE");
    }

    @Test
    void theUnreadCountIsForOneOwner() {
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(12L);

        long unread = notifications.countUnread(10);

        assertThat(unread).isEqualTo(12L);
        Sent sent = count(Long.class);
        assertThat(sent.args()).containsExactly(10L);
        assertThat(sent.sql()).isEqualTo("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE");
    }

    @Test
    void theStaffBadgeIsOneStatementWithTheOwnersUnreadCountAndTheWaitingAlerts() throws SQLException {
        LayoutBadge none = notifications.badgeForStaff(20);

        // Nothing came back from the mock: an empty badge, never null.
        assertThat(none).isEqualTo(new LayoutBadge(0, 0));
        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql())
                .contains("FROM notifications WHERE user_id = ? AND is_read = FALSE) AS unread")
                .contains("COUNT(DISTINCT e.ticket_id)")
                .contains("e.acknowledged_at IS NULL AND t.status IN ('OPEN','IN_PROGRESS')")
                .contains("AS open_alerts");
        // Both columns the mapper reads are aliases of the outer SELECT.
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("unread")).thenReturn(2L);
        when(row.getLong("open_alerts")).thenReturn(1L);
        assertThat(sent.mapper().mapRow(row, 0)).isEqualTo(new LayoutBadge(2, 1));
    }

    @Test
    void everyNotificationStatementFiltersOnTheOwner() throws IOException {
        String source = Files.readString(
                Path.of("src/main/java/com/rootcause/fixdesk/comment/JdbcNotificationDao.java"));
        List<String> statements = sqlConstants(source);

        assertThat(statements).hasSize(6);
        for (String sql : statements) {
            if (sql.startsWith("INSERT")) {
                assertThat(sql).contains("(user_id, ticket_id, message)");
            } else {
                assertThat(sql).as(sql).contains("user_id = ?");
            }
        }
    }

    // ---- JdbcEscalationDao ----

    @Test
    void theTicketIsReadUnderARowLock() throws SQLException {
        Optional<TicketUrgencyState> none = escalations.lockTicket(7);

        assertThat(none).isEmpty();
        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql()).isEqualTo("SELECT id, status, urgency_level FROM tickets WHERE id = ? FOR UPDATE");
        assertThat(mapperReadsOnlySelectedColumns(sent, "FROM tickets")).isInstanceOf(TicketUrgencyState.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void anAlertExistsWhenAnyRowOfThatTicketAndLevelIsThere(int rows) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(rows);

        boolean exists = escalations.exists(7, "LIFE_SAFETY");

        assertThat(exists).isEqualTo(rows > 0);
        Sent sent = count(Integer.class);
        assertThat(sent.args()).containsExactly(7L, "LIFE_SAFETY");
        assertThat(sent.sql()).isEqualTo("SELECT COUNT(*) FROM escalations WHERE ticket_id = ? AND level = ?");
    }

    @Test
    void theFirstPersonOnDutyIsActiveOfTheRoleGivenAndOnDutyComesBeforeBusy() throws SQLException {
        Optional<Long> nobody = escalations.firstOnDuty("TECHNICIAN");

        assertThat(nobody).isEmpty();
        Sent sent = query();
        // The role is a bound parameter too, although it only ever comes from the code.
        assertThat(sent.args()).containsExactly("TECHNICIAN");
        assertThat(sent.sql()).contains("WHERE role = ? AND active = TRUE AND duty_status IN ('ON_DUTY','BUSY')")
                .contains("ORDER BY CASE duty_status WHEN 'ON_DUTY' THEN 0 ELSE 1 END, id LIMIT 1")
                .doesNotContain("OFF_DUTY").doesNotContain("ON_LEAVE");
        mapperReadsOnlySelectedColumns(sent, "FROM users");
    }

    @Test
    void theAdminsAreTheActiveOnesInAFixedOrder() throws SQLException {
        escalations.activeAdmins();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).isEqualTo("SELECT id FROM users WHERE role = 'ADMIN' AND active = TRUE ORDER BY id");
        mapperReadsOnlySelectedColumns(sent, "FROM users");
    }

    @Test
    void aStepIsInsertedWithItsContactChannelAndTimeAndWithoutAnAcknowledgement() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 4L);

        long id = escalations.insertStep(7, "LIFE_SAFETY", 1, 2L, "IN_APP", AT);

        assertThat(id).isEqualTo(4L);
        String sql = preparedSql(connection);
        assertThat(placeholders(sql)).isEqualTo(6);
        assertThat(sql).contains("INSERT INTO escalations (ticket_id, level, step, contacted_id, channel, sent_at)")
                .contains("VALUES (?, ?, ?, ?, ?, ?)").doesNotContain("acknowledged");
        verify(statement).setLong(1, 7L);
        verify(statement).setString(2, "LIFE_SAFETY");
        verify(statement).setInt(3, 1);
        verify(statement).setLong(4, 2L);
        verify(statement).setString(5, "IN_APP");
        verify(statement).setTimestamp(6, Timestamp.valueOf(AT));
        verifyNoMoreInteractions(statement);
    }

    @Test
    void aStepWithNobodyContactedStoresNull() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 5L);

        escalations.insertStep(7, "LIFE_SAFETY", 1, null, "IN_APP", AT);

        verify(statement).setNull(4, Types.BIGINT);
        verify(statement, org.mockito.Mockito.never()).setLong(eq(4), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void anEscalationIsFoundByItsId() throws SQLException {
        Optional<EscalationRef> none = escalations.findById(4);

        assertThat(none).isEmpty();
        Sent sent = query();
        assertThat(sent.args()).containsExactly(4L);
        assertThat(sent.sql()).isEqualTo("SELECT id, ticket_id, level, acknowledged_at FROM escalations WHERE id = ?");
        assertThat(mapperReadsOnlySelectedColumns(sent, "FROM escalations")).isInstanceOf(EscalationRef.class);
    }

    @Test
    void anAcknowledgementMatchesOnlyTheRowsOfTheTicketThatNobodyAcknowledgedYet() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(2);

        int rows = escalations.acknowledgeTicket(7, 20, AT);

        assertThat(rows).isEqualTo(2);
        Sent sent = update();
        // The time and the person for SET, then the ticket for the WHERE clause.
        assertThat(sent.args()).containsExactly(Timestamp.valueOf(AT), 20L, 7L);
        assertThat(sent.sql()).contains("SET acknowledged_at = ?, acknowledged_by = ?")
                .contains("WHERE ticket_id = ? AND acknowledged_at IS NULL");
    }

    /** What "waiting" means, in the words of the banner count. */
    private static final String WAITS = "e.acknowledged_at IS NULL AND t.status IN ('OPEN','IN_PROGRESS')";

    @Test
    void theWaitingAlertsAreEveryUnacknowledgedRowOfAnActiveTicketOldestFirstWithALimitOfTheirOwn()
            throws SQLException {
        escalations.waiting(200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(200);
        assertThat(sent.sql()).contains("JOIN tickets t ON t.id = e.ticket_id")
                .contains("JOIN locations l ON l.id = t.location_id")
                .contains("LEFT JOIN users c ON c.id = e.contacted_id")
                .contains("LEFT JOIN users a ON a.id = e.acknowledged_by")
                .contains("WHERE " + WAITS)
                // Oldest first: no number of newer rows pushes a waiting alert out of the list.
                .contains("ORDER BY e.sent_at, e.id LIMIT ?")
                .doesNotContain("DESC").doesNotContain("NOT (")
                .doesNotContain("t.title").doesNotContain("description");
        Object mapped = mapperReadsOnlySelectedColumns(sent, "FROM escalations e");
        assertThat(mapped).isInstanceOf(AlertRow.class);
    }

    @Test
    void theNumberOfWaitingAlertsIsCountedWithTheSameConditionAndNoLimit() {
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(212L);

        long count = escalations.countWaiting();

        assertThat(count).isEqualTo(212);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), eq(Long.class));
        assertThat(sql.getValue()).startsWith("SELECT COUNT(*) FROM escalations e JOIN tickets t ON t.id = e.ticket_id")
                .contains("WHERE " + WAITS).doesNotContain("LIMIT").doesNotContain("?");
    }

    @Test
    void aWaitingCountThatComesBackEmptyIsZero() {
        assertThat(escalations.countWaiting()).isZero();
    }

    @Test
    void theRecentAlertsAreTheNewestRowsThatNoLongerWaitAndCarryNoTicketText() throws SQLException {
        escalations.recent(100);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(100);
        assertThat(sent.sql()).contains("JOIN tickets t ON t.id = e.ticket_id")
                .contains("JOIN locations l ON l.id = t.location_id")
                .contains("LEFT JOIN users c ON c.id = e.contacted_id")
                .contains("LEFT JOIN users a ON a.id = e.acknowledged_by")
                // Exactly the rows the waiting list does not hold: acknowledged, or the ticket is finished.
                .contains("WHERE NOT (" + WAITS + ")")
                .contains("ORDER BY e.sent_at DESC, e.id DESC LIMIT ?")
                .doesNotContain("t.title").doesNotContain("description");
        Object mapped = mapperReadsOnlySelectedColumns(sent, "FROM escalations e");
        assertThat(mapped).isInstanceOf(AlertRow.class);
    }

    @Test
    void thePageAndTheBannerUseTheSameWordsForAnAlertThatWaits() throws IOException {
        // The banner counts with this condition; a page that used another one could disagree with it.
        String banner = Files.readString(
                Path.of("src/main/java/com/rootcause/fixdesk/comment/JdbcNotificationDao.java"));
        String page = Files.readString(
                Path.of("src/main/java/com/rootcause/fixdesk/comment/JdbcEscalationDao.java"));

        assertThat(banner).containsOnlyOnce(WAITS);
        // The waiting list, its count, and the recent list as the opposite.
        assertThat(page.split(Pattern.quote(WAITS), -1)).hasSize(4);
    }

    @Test
    void noEscalationRowIsEverDeletedAndTheOnlyUpdateIsTheAcknowledgement() throws IOException {
        String source = Files.readString(
                Path.of("src/main/java/com/rootcause/fixdesk/comment/JdbcEscalationDao.java"));
        List<String> statements = sqlConstants(source);

        assertThat(statements).hasSize(10);
        assertThat(statements).noneMatch(sql -> sql.startsWith("DELETE"));
        assertThat(statements.stream().filter(sql -> sql.startsWith("UPDATE"))).singleElement()
                .satisfies(sql -> assertThat(sql).contains("acknowledged_at IS NULL"));
    }

    // ---- all three: constants only ----

    @ParameterizedTest
    @ValueSource(strings = {"JdbcCommentDao", "JdbcNotificationDao", "JdbcEscalationDao"})
    void noStatementIsBuiltByJoiningStringsAndNothingIsEverDeleted(String dao) throws IOException {
        String source = Files.readString(Path.of("src/main/java/com/rootcause/fixdesk/comment/" + dao + ".java"));

        // Every statement is a constant: no "+" next to a quote, no String.format, no builder.
        assertThat(source).doesNotContain("\" +").doesNotContain("+ \"").doesNotContain("String.format")
                .doesNotContain("StringBuilder").doesNotContain(".formatted(").doesNotContain("DELETE")
                .doesNotContain("TRUNCATE").doesNotContain("DROP ");
        assertThat(sqlConstants(source)).isNotEmpty();
    }

    /** The text of every "private static final String" constant of a DAO source file, on one line each. */
    private static List<String> sqlConstants(String source) {
        List<String> statements = new ArrayList<>();
        Matcher constant = Pattern.compile(
                "private static final String \\w+ =\\s*(\"\"\"(.*?)\"\"\"|\"([^\"]*)\");", Pattern.DOTALL)
                .matcher(source);
        while (constant.find()) {
            String text = constant.group(2) != null ? constant.group(2) : constant.group(3);
            statements.add(text.trim().replaceAll("\\s+", " "));
        }
        return statements;
    }
}
