package com.rootcause.fixdesk.workflow;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

/**
 * No database is needed here. Each workflow DAO method runs against a mocked
 * JdbcTemplate and the test looks at what it sent: the number of "?" must equal the
 * number of arguments, the arguments must be in the order of the "?", the guards
 * must be in the SQL, and every column a row mapper reads must be in the SELECT
 * list. SQL syntax itself is only proven by running against MySQL.
 */
class WorkflowDaoArgumentsTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcStatusDao status = new JdbcStatusDao(jdbc);
    private final JdbcStatusHistoryDao history = new JdbcStatusHistoryDao(jdbc);
    private final JdbcIncidentDao incidents = new JdbcIncidentDao(jdbc);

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
     *
     * @param from where the SELECT list ends, for example "FROM tickets t". The first
     *             FROM is not always the right one: a list may hold a sub-select.
     */
    private static void mapperReadsOnlySelectedColumns(Sent sent, String from) throws SQLException {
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

        sent.mapper().mapRow(row, 0);

        assertThat(sent.sql()).contains(from);
        String selectList = sent.sql().substring(0, sent.sql().lastIndexOf(from));
        assertThat(labels).isNotEmpty();
        for (String label : labels) {
            assertThat(selectList).as("SELECT list has " + label).containsPattern("\\b" + label + "\\b");
        }
    }

    // ---- JdbcStatusDao: every change names the status it expects ----

    @Test
    void startAsTechnicianTakesAFreeOrOwnOpenTicketOnly() {
        status.startAsTechnician(7, 20);

        Sent sent = update();
        // The new assignee for SET, then the id and the same technician for the WHERE clause.
        assertThat(sent.args()).containsExactly(20L, 7L, 20L);
        assertThat(sent.sql())
                .contains("SET status = 'IN_PROGRESS', assignee_id = ?")
                .contains("WHERE id = ? AND status = 'OPEN' AND (assignee_id IS NULL OR assignee_id = ?)");
    }

    @Test
    void startAsAdminKeepsAnExistingAssigneeAndNeedsAnOpenTicket() {
        status.startAsAdmin(7, 1);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(1L, 7L);
        assertThat(sent.sql())
                .contains("SET status = 'IN_PROGRESS', assignee_id = COALESCE(assignee_id, ?)")
                .contains("WHERE id = ? AND status = 'OPEN'");
    }

    @Test
    void resolveAsAssigneeIsGuardedByTheStatusAndTheAssignee() {
        status.resolveAsAssignee(7, 20, "Replaced the lamp.");

        Sent sent = update();
        assertThat(sent.args()).containsExactly("Replaced the lamp.", 7L, 20L);
        assertThat(sent.sql())
                .contains("SET status = 'RESOLVED', resolution_note = ?")
                .contains("WHERE id = ? AND status = 'IN_PROGRESS' AND assignee_id = ?")
                .doesNotContain("closed_at");
    }

    @Test
    void resolveAsAdminIsGuardedByTheStatusOnly() {
        status.resolveAsAdmin(7, "Replaced the lamp.");

        Sent sent = update();
        assertThat(sent.args()).containsExactly("Replaced the lamp.", 7L);
        assertThat(sent.sql())
                .contains("SET status = 'RESOLVED', resolution_note = ?")
                .contains("WHERE id = ? AND status = 'IN_PROGRESS'")
                .doesNotContain("assignee_id");
    }

    @Test
    void closeAsAdminSetsTheCloseTimeAndNeedsAResolvedTicket() {
        status.closeAsAdmin(7);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql())
                .contains("SET status = 'CLOSED', closed_at = NOW()")
                .contains("WHERE id = ? AND status = 'RESOLVED'");
    }

    @Test
    void confirmByOwnerIsGuardedByTheStatusAndTheReporter() {
        status.confirmByOwner(7, 10);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(7L, 10L);
        assertThat(sent.sql())
                .contains("SET status = 'CLOSED', closed_at = NOW()")
                .contains("WHERE id = ? AND status = 'RESOLVED' AND reporter_id = ?");
    }

    @Test
    void reopenByOwnerIsGuardedByTheStatusAndTheReporterAndKeepsTheAssignee() {
        status.reopenByOwner(7, 10);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(7L, 10L);
        assertThat(sent.sql())
                .contains("SET status = 'IN_PROGRESS'")
                .contains("WHERE id = ? AND status = 'RESOLVED' AND reporter_id = ?")
                .doesNotContain("assignee_id").doesNotContain("closed_at");
    }

    @Test
    void rateByOwnerMatchesOnlyAClosedTicketOfTheReporterThatHasNoRatingYet() {
        status.rateByOwner(7, 10, 4, "Quick and friendly.");

        Sent sent = update();
        // Rating and comment for SET, then the id and the reporter for the WHERE clause.
        assertThat(sent.args()).containsExactly(4, "Quick and friendly.", 7L, 10L);
        assertThat(sent.sql())
                .contains("SET rating = ?, rating_comment = ?")
                .contains("WHERE id = ? AND reporter_id = ? AND status = 'CLOSED' AND rating IS NULL");
    }

    @Test
    void aRatingWithoutACommentSendsNull() {
        status.rateByOwner(7, 10, 5, null);

        assertThat(update().args()).containsExactly(5, null, 7L, 10L);
    }

    @Test
    void countInProgressByAssigneeCountsOnlyTicketsInProgress() {
        assertThat(status.countInProgressByAssignee(20)).as("a mock that counts nothing").isZero();

        Sent sent = count();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).contains("WHERE assignee_id = ? AND status = 'IN_PROGRESS'");
    }

    @Test
    void countInProgressByAssigneeReadsWhatIsCommittedNowAndNotAnOlderSnapshot() {
        status.countInProgressByAssignee(20);

        // A locking read: a plain SELECT would count the rows as they were when the transaction first read.
        assertThat(count().sql()).endsWith("FOR SHARE");
    }

    @Test
    void countInProgressByAssigneeReturnsWhatTheDatabaseCounted() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(2);

        assertThat(status.countInProgressByAssignee(20)).isEqualTo(2);
    }

    @Test
    void findRatingCommentSendsTheIdAndReadsOnlyThatColumn() throws SQLException {
        assertThat(status.findRatingComment(7)).as("no row").isNull();

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql()).isEqualTo("SELECT rating_comment FROM tickets WHERE id = ?");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets");
    }

    // ---- JdbcStatusHistoryDao ----

    @Test
    void historyFindByTicketSendsTheIdOldestFirstAndReadsOnlySelectedColumns() throws SQLException {
        history.findByTicket(7);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql())
                .contains("FROM ticket_status_history h JOIN users u ON u.id = h.changed_by")
                .contains("WHERE h.ticket_id = ? ORDER BY h.changed_at, h.id");
        mapperReadsOnlySelectedColumns(sent, "FROM ticket_status_history");
    }

    @Test
    void aHistoryRowKeepsItsNoteAndANewTicketsRowHasNoFromStatus() throws SQLException {
        history.findByTicket(7);
        ResultSet row = mock(ResultSet.class);
        when(row.getString("to_status")).thenReturn("OPEN");
        when(row.getString("changed_by_name")).thenReturn("Aina");
        when(row.getTimestamp("changed_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:00:00"));

        StatusHistoryEntry entry = (StatusHistoryEntry) query().mapper().mapRow(row, 0);

        assertThat(entry.fromStatus()).isNull();
        assertThat(entry.fromLabel()).isEqualTo("New");
        assertThat(entry.toLabel()).isEqualTo("Open");
        assertThat(entry.changedByName()).isEqualTo("Aina");
        assertThat(entry.note()).isNull();
    }

    // ---- JdbcIncidentDao ----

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

    @Test
    void incidentInsertSetsTitleLocationAndCreatorAndLeavesTheStatusToItsDefault() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 3L);

        long id = incidents.insert("Wi-Fi down in Computer Lab 2", 2L, 20);

        assertThat(id).isEqualTo(3L);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(connection).prepareStatement(sql.capture(), eq(Statement.RETURN_GENERATED_KEYS));
        assertThat(placeholders(sql.getValue())).isEqualTo(3);
        assertThat(sql.getValue()).isEqualTo("INSERT INTO incidents (title, location_id, created_by) VALUES (?, ?, ?)");
        verify(statement).setString(1, "Wi-Fi down in Computer Lab 2");
        verify(statement).setLong(2, 2L);
        verify(statement).setLong(3, 20L);
        verifyNoMoreInteractions(statement);
    }

    @Test
    void anIncidentWithoutALocationStoresNull() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 4L);

        incidents.insert("Wi-Fi down across the faculty", null, 1);

        verify(statement).setString(1, "Wi-Fi down across the faculty");
        verify(statement).setNull(2, Types.BIGINT);
        verify(statement).setLong(3, 1L);
        verifyNoMoreInteractions(statement);
    }

    @Test
    void incidentFindByIdSendsTheIdAndReadsOnlySelectedColumns() throws SQLException {
        incidents.findById(3);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(3L);
        assertThat(sent.sql()).contains("LEFT JOIN locations l ON l.id = i.location_id").contains("WHERE i.id = ?");
        mapperReadsOnlySelectedColumns(sent, "FROM incidents i");
    }

    @Test
    void anIncidentWithoutALocationOrAResolveTimeMapsToNulls() throws SQLException {
        incidents.findById(3);
        ResultSet row = mock(ResultSet.class);
        when(row.wasNull()).thenReturn(true);
        when(row.getString("status")).thenReturn("OPEN");
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:00:00"));

        Incident incident = (Incident) query().mapper().mapRow(row, 0);

        assertThat(incident.locationId()).isNull();
        assertThat(incident.locationLabel()).isNull();
        assertThat(incident.resolvedAt()).isNull();
        assertThat(incident.open()).isTrue();
    }

    @Test
    void incidentFindAllTakesNoArgumentsCountsTheTicketsAndListsOpenOnesFirst() throws SQLException {
        incidents.findAll();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql())
                .contains("(SELECT COUNT(*) FROM tickets t WHERE t.incident_id = i.id) AS ticket_count")
                .contains("AND t.status IN ('OPEN','IN_PROGRESS')) AS active_count")
                .contains("ORDER BY (i.status = 'OPEN') DESC, i.created_at DESC, i.id DESC");
        mapperReadsOnlySelectedColumns(sent, "FROM incidents i");
    }

    @Test
    void incidentFindTicketsSendsTheIncidentIdOldestFirst() throws SQLException {
        incidents.findTickets(3);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(3L);
        assertThat(sent.sql()).contains("LEFT JOIN users a ON a.id = t.assignee_id")
                .contains("WHERE t.incident_id = ? ORDER BY t.created_at, t.id");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void incidentFindUnlinkedActiveLeavesOutLinkedAndFinishedTickets() throws SQLException {
        incidents.findUnlinkedActive();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql())
                .contains("WHERE t.incident_id IS NULL AND t.status IN ('OPEN','IN_PROGRESS')")
                .contains("ORDER BY t.created_at, t.id");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void linkChecksTheTicketAndTheIncidentInOneStatement() {
        incidents.link(5, 3);

        Sent sent = update();
        // The incident for SET, the ticket for the WHERE clause, the incident again for the EXISTS check.
        assertThat(sent.args()).containsExactly(3L, 5L, 3L);
        assertThat(sent.sql())
                .contains("UPDATE tickets SET incident_id = ?")
                .contains("WHERE id = ? AND incident_id IS NULL AND status IN ('OPEN','IN_PROGRESS')")
                .contains("AND EXISTS (SELECT 1 FROM incidents i WHERE i.id = ? AND i.status = 'OPEN')");
    }

    @Test
    void detachClearsTheLinkOnlyWhileTheTicketBelongsToThisIncidentAndLeavesTheStatusAlone() {
        incidents.detach(5, 3);

        Sent sent = update();
        // The ticket, its incident, and the incident again for the EXISTS check.
        assertThat(sent.args()).containsExactly(5L, 3L, 3L);
        assertThat(sent.sql())
                .contains("UPDATE tickets SET incident_id = NULL")
                .contains("WHERE id = ? AND incident_id = ?")
                .doesNotContain("status = ?").doesNotContain("SET status");
    }

    @Test
    void detachNeedsTheIncidentToBeOpenInTheSameStatement() {
        incidents.detach(5, 3);

        // An incident resolved between the check in the service and this UPDATE keeps its tickets.
        assertThat(update().sql())
                .contains("AND EXISTS (SELECT 1 FROM incidents i WHERE i.id = ? AND i.status = 'OPEN')");
    }

    @Test
    void detachReturnsTheNumberOfRowsMatched() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(incidents.detach(5, 3)).isEqualTo(1);
    }

    @Test
    void countActiveTicketsCountsOpenAndInProgressTicketsOfTheIncident() {
        assertThat(incidents.countActiveTickets(3)).as("a mock that counts nothing").isZero();

        Sent sent = count();
        assertThat(sent.args()).containsExactly(3L);
        assertThat(sent.sql()).contains("WHERE incident_id = ? AND status IN ('OPEN','IN_PROGRESS')");
    }

    @Test
    void markResolvedSetsTheResolveTimeAndNeedsAnOpenIncident() {
        incidents.markResolved(3);

        Sent sent = update();
        // The incident for the WHERE clause, and again for the tickets that are looked for.
        assertThat(sent.args()).containsExactly(3L, 3L);
        assertThat(sent.sql())
                .contains("UPDATE incidents SET status = 'RESOLVED', resolved_at = NOW()")
                .contains("WHERE id = ? AND status = 'OPEN'");
    }

    @Test
    void markResolvedLooksForATicketThatIsStillActiveInTheSameStatement() {
        incidents.markResolved(3);

        // No count first and an UPDATE after it: a ticket linked in between would be missed.
        String sql = update().sql().replaceAll("\\s+", " ");
        assertThat(sql).contains("AND NOT EXISTS (SELECT 1 FROM tickets t "
                + "WHERE t.incident_id = ? AND t.status IN ('OPEN','IN_PROGRESS'))");
    }

    @Test
    void markResolvedReturnsTheNumberOfRowsMatchedSoTheCallerKnowsWhetherTheIncidentIsResolved() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0, 1);

        assertThat(incidents.markResolved(3)).as("a ticket is still active").isZero();
        assertThat(incidents.markResolved(3)).as("nothing is left").isEqualTo(1);
    }

    // ---- what the workflow package never does ----

    /** Every SQL statement written in the workflow package: the text blocks and the one-line constants. */
    private static List<String> workflowSql() throws IOException {
        Pattern textBlock = Pattern.compile("\"\"\"(.*?)\"\"\"", Pattern.DOTALL);
        Pattern oneLine = Pattern.compile("\"((?:SELECT|INSERT|UPDATE|DELETE|REPLACE|TRUNCATE|DROP|ALTER)\\b[^\"]*)\"");
        List<String> statements = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/rootcause/fixdesk/workflow"))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String source = Files.readString(file);
                for (Pattern pattern : List.of(textBlock, oneLine)) {
                    Matcher sql = pattern.matcher(source);
                    while (sql.find()) {
                        statements.add(sql.group(1).strip().toUpperCase(Locale.ROOT));
                    }
                }
            }
        }
        return statements;
    }

    @Test
    void nothingInTheWorkflowPackageDeletesARowOrChangesAHistoryTable() throws IOException {
        List<String> statements = workflowSql();

        assertThat(statements).as("the SQL constants were found").hasSizeGreaterThanOrEqualTo(20);
        for (String sql : statements) {
            assertThat(sql).as(sql).doesNotStartWith("DELETE").doesNotStartWith("TRUNCATE")
                    .doesNotStartWith("DROP").doesNotStartWith("ALTER").doesNotStartWith("REPLACE")
                    .doesNotContain("DELETE FROM");
            if (sql.startsWith("UPDATE") || sql.startsWith("INSERT")) {
                // History tables are append-only, and this package only reads them.
                String target = sql.split("\\s+")[sql.startsWith("UPDATE") ? 1 : 2];
                assertThat(target).as(sql).isIn("TICKETS", "INCIDENTS");
                assertThat(sql).as(sql).doesNotContain("TICKET_STATUS_HISTORY").doesNotContain("AUDIT_LOG")
                        .doesNotContain("AI_DECISIONS").doesNotContain("AI_ACTIONS").doesNotContain("ESCALATIONS");
            }
        }
    }

    @Test
    void noSourceFileInTheWorkflowPackageHoldsADeleteStatement() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/rootcause/fixdesk/workflow"))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                assertThat(Files.readString(file).toUpperCase(Locale.ROOT))
                        .as(file.toString()).doesNotContain("DELETE FROM");
            }
        }
    }

    @Test
    void everyTicketStatusUpdateNamesTheStatusItExpects() throws IOException {
        // SR-2: a status change that lost a race must match no row.
        for (String sql : workflowSql()) {
            if (sql.startsWith("UPDATE TICKETS SET STATUS")) {
                assertThat(sql.substring(sql.indexOf("WHERE"))).as(sql).containsPattern("STATUS = '[A-Z_]+'");
            }
        }
    }
}
