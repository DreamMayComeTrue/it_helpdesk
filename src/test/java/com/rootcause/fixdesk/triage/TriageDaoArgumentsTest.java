package com.rootcause.fixdesk.triage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * No database is needed here. Each triage DAO method runs against a mocked
 * JdbcTemplate and the test looks at what it sent: the number of "?" must equal the
 * number of arguments, the arguments must be in the order of the "?", the guards
 * must be in the SQL, and every column a row mapper reads must be in the SELECT
 * list. SQL syntax itself is only proven by running against MySQL.
 */
class TriageDaoArgumentsTest {

    private static final Path TRIAGE_SOURCES = Path.of("src/main/java/com/rootcause/fixdesk/triage");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcTriageDao triage = new JdbcTriageDao(jdbc);
    private final JdbcAiDecisionDao decisions = new JdbcAiDecisionDao(jdbc);
    private final JdbcAiActionDao actions = new JdbcAiActionDao(jdbc);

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

    /** A row in which every column that can be NULL is NULL. */
    private static ResultSet rowOfNulls() throws SQLException {
        ResultSet row = mock(ResultSet.class);
        when(row.wasNull()).thenReturn(true);
        when(row.getTimestamp(anyString())).thenReturn(Timestamp.valueOf("2026-12-01 09:00:00"));
        return row;
    }

    // ---- JdbcTriageDao: assessment ----

    @Test
    void findForAssessmentSendsTheIdAndReadsOnlySelectedColumns() throws SQLException {
        assertThat(triage.findForAssessment(7)).as("no row").isEmpty();

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql())
                .contains("c.weight AS category_weight")
                .contains("l.is_critical AS location_critical")
                .contains("WHERE o.location_id = t.location_id AND o.status IN ('OPEN','IN_PROGRESS')) "
                        + "AS active_at_location")
                .contains("WHERE t.id = ?");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void findForAssessmentMapsTheFormAnswersTheWeightAndTheCount() throws SQLException {
        triage.findForAssessment(7);
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(7L);
        when(row.getString("status")).thenReturn("OPEN");
        when(row.getString("priority")).thenReturn("PENDING");
        when(row.getString("urgency_level")).thenReturn("NONE");
        when(row.getBoolean("form_in_danger")).thenReturn(true);
        when(row.getBoolean("form_has_alternative")).thenReturn(false);
        when(row.getBoolean("location_critical")).thenReturn(true);
        when(row.getInt("category_weight")).thenReturn(65);
        when(row.getInt("active_at_location")).thenReturn(3);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:00:00"));

        TriageInput in = (TriageInput) query().mapper().mapRow(row, 0);

        assertThat(in.ticketId()).isEqualTo(7);
        assertThat(in.formInDanger()).isTrue();
        assertThat(in.formHasAlternative()).isFalse();
        assertThat(in.locationCritical()).isTrue();
        assertThat(in.categoryWeight()).isEqualTo(65);
        assertThat(in.activeReportsAtLocation()).isEqualTo(3);
        assertThat(in.prioritySource()).isNull();
    }

    @Test
    void findOpenForDuplicateCheckLeavesTheTicketItselfOutAndBindsTheLimit() throws SQLException {
        triage.findOpenForDuplicateCheck(8, 30);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(8L, 30);
        assertThat(sent.sql())
                .contains("WHERE t.status IN ('OPEN','IN_PROGRESS') AND t.id <> ?")
                .contains("ORDER BY t.created_at DESC, t.id DESC LIMIT ?");
        // Nothing about the people involved is selected.
        assertThat(sent.sql()).doesNotContain("reporter").doesNotContain("users").doesNotContain("description");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void findPendingIdsTakesActiveTicketsWithoutAPriorityOrWithoutUrgencyFlagsOldestFirstAndBindsTheLimit()
            throws SQLException {
        triage.findPendingIds(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20);
        assertThat(sent.sql())
                .contains("WHERE status IN ('OPEN','IN_PROGRESS')")
                // An override made before the first assessment still gets its urgency worked out.
                .contains("AND (priority = 'PENDING' OR (priority_source = 'ADMIN' AND danger_now IS NULL))")
                .contains("ORDER BY created_at, id LIMIT ?");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets");
    }

    @Test
    void applyAssessmentNeverMatchesAFinishedTicketOrAnAdminOverride() {
        triage.applyAssessment(7, "CRITICAL", 90, "RULES", true, false, "LIFE_SAFETY");

        Sent sent = update();
        // The six new values for SET in the order of the columns, then the id for the WHERE clause.
        assertThat(sent.args()).containsExactly("CRITICAL", 90, "RULES", true, false, "LIFE_SAFETY", 7L);
        assertThat(sent.sql())
                .contains("SET priority = ?, priority_score = ?, priority_source = ?, danger_now = ?, "
                        + "sole_access_lost = ?,")
                .contains("urgency_level = ?, updated_at = updated_at")
                .contains("WHERE id = ? AND status IN ('OPEN','IN_PROGRESS')")
                .contains("AND (priority_source IS NULL OR priority_source <> 'ADMIN')");
        assertThat(sent.sql()).doesNotContain("assignee_id").doesNotContain("SET status");
    }

    @Test
    void applyAssessmentReturnsTheNumberOfRowsMatched() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(triage.applyAssessment(7, "HIGH", 70, "RULES", false, false, "NONE")).isEqualTo(1);
    }

    @Test
    void applyUrgencyOnlyWritesTheUrgencyAndTheTwoAnswersAndNeverThePriority() {
        triage.applyUrgencyOnly(7, "LIFE_SAFETY", true, false);

        Sent sent = update();
        // The three new values for SET in the order of the columns, then the id for the WHERE clause.
        assertThat(sent.args()).containsExactly("LIFE_SAFETY", true, false, 7L);
        assertThat(sent.sql().strip().replaceAll("\\s+", " ")).isEqualTo(
                "UPDATE tickets SET urgency_level = ?, danger_now = ?, sole_access_lost = ?, updated_at = updated_at "
                        + "WHERE id = ? AND status IN ('OPEN','IN_PROGRESS')");
        // What an admin set stays as it is: the priority, its score and its source are not named at all.
        assertThat(sent.sql()).doesNotContain("priority").doesNotContain("assignee_id").doesNotContain("SET status");
    }

    @Test
    void applyUrgencyOnlyReturnsTheNumberOfRowsMatched() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(triage.applyUrgencyOnly(7, "ACCESS_CRITICAL", false, true)).isEqualTo(1);
    }

    @Test
    void findUrgencyFlagsSendsTheIdAndReadsOnlyTheTwoColumns() throws SQLException {
        assertThat(triage.findUrgencyFlags(7)).isEmpty();

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql()).isEqualTo("SELECT danger_now, sole_access_lost FROM tickets WHERE id = ?");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets");
        assertThat(sent.mapper().mapRow(rowOfNulls(), 0)).isEqualTo(UrgencyFlags.UNKNOWN);
    }

    // ---- JdbcTriageDao: override and assignment ----

    @Test
    void applyOverrideSetsTheSourceAdminAndNeedsAnActiveTicket() {
        triage.applyOverride(7, "HIGH", 60);

        Sent sent = update();
        assertThat(sent.args()).containsExactly("HIGH", 60, 7L);
        assertThat(sent.sql())
                .contains("SET priority = ?, priority_score = ?, priority_source = 'ADMIN', updated_at = updated_at")
                .contains("WHERE id = ? AND status IN ('OPEN','IN_PROGRESS')");
        // An override changes the priority only: never the urgency, the assignee or the status.
        assertThat(sent.sql()).doesNotContain("urgency_level").doesNotContain("assignee_id")
                .doesNotContain("danger_now").doesNotContain("SET status");
    }

    @Test
    void assignChecksTheTicketAndTheTechnicianInOneStatement() {
        triage.assign(7, 2);

        Sent sent = update();
        // The technician for the join, then the ticket for the WHERE clause.
        assertThat(sent.args()).containsExactly(2L, 7L);
        assertThat(sent.sql())
                .contains("UPDATE tickets t JOIN users u ON u.id = ?")
                .contains("SET t.assignee_id = u.id")
                .contains("WHERE t.id = ? AND t.status = 'OPEN'")
                .contains("AND u.role = 'TECHNICIAN' AND u.active = TRUE AND u.duty_status IN ('ON_DUTY','BUSY')");
        // The status stays OPEN: the technician starts the ticket.
        assertThat(sent.sql()).doesNotContain("IN_PROGRESS").doesNotContain("t.status =  ?");
    }

    @Test
    void assignableTechniciansAreActiveOnDutyOrBusyTechniciansOnly() throws SQLException {
        triage.assignableTechnicians();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql())
                .contains("WHERE role = 'TECHNICIAN' AND active = TRUE AND duty_status IN ('ON_DUTY','BUSY')")
                .contains("ORDER BY FIELD(duty_status, 'ON_DUTY', 'BUSY'), name");
        assertThat(sent.sql()).doesNotContain("password").doesNotContain("email").doesNotContain("pin");
        mapperReadsOnlySelectedColumns(sent, "FROM users");
    }

    @Test
    void workloadCountsOpenInProgressAndResolvedTicketsOfEveryActiveTechnician() throws SQLException {
        triage.workload();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql())
                .contains("COALESCE(SUM(t.status = 'OPEN'), 0)        AS open_assigned")
                .contains("COALESCE(SUM(t.status = 'IN_PROGRESS'), 0) AS in_progress")
                .contains("COALESCE(SUM(t.status = 'RESOLVED'), 0)    AS awaiting_confirmation")
                .contains("LEFT JOIN tickets t ON t.assignee_id = u.id AND t.status IN "
                        + "('OPEN','IN_PROGRESS','RESOLVED')")
                .contains("WHERE u.role = 'TECHNICIAN' AND u.active = TRUE")
                .contains("GROUP BY u.id, u.name, u.duty_status")
                .contains("ORDER BY u.name");
        assertThat(sent.sql()).doesNotContain("password").doesNotContain("email").doesNotContain("pin");
        mapperReadsOnlySelectedColumns(sent, "FROM users u");
    }

    // ---- JdbcTriageDao: the queue ----

    @Test
    void theTechniciansWaitingListHoldsFreeOpenTicketsAndTheirOwn() throws SQLException {
        triage.waitingForTechnician(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql())
                .contains("WHERE t.status = 'OPEN' AND (t.assignee_id IS NULL OR t.assignee_id = ?)")
                .endsWith(" ORDER BY t.created_at, t.id");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void theAdminsWaitingListHoldsEveryOpenTicket() throws SQLException {
        triage.waitingAll();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains(" WHERE t.status = 'OPEN' ORDER BY t.created_at, t.id")
                .doesNotContain("t.assignee_id = ?");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void theTechniciansInProgressListHoldsOnlyTheirOwnTickets() throws SQLException {
        triage.inProgressFor(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L);
        assertThat(sent.sql()).contains("WHERE t.status = 'IN_PROGRESS' AND t.assignee_id = ?")
                .endsWith(" ORDER BY t.created_at, t.id");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void theAdminsInProgressListHoldsEveryTicketInProgress() throws SQLException {
        triage.inProgressAll();

        Sent sent = queryWithoutArguments();
        assertThat(sent.sql()).contains(" WHERE t.status = 'IN_PROGRESS' ORDER BY t.created_at, t.id");
        mapperReadsOnlySelectedColumns(sent, "FROM tickets t");
    }

    @Test
    void everyQueueListReadsTheReasonOfTheNewestDecision() {
        triage.waitingAll();

        assertThat(queryWithoutArguments().sql()).contains(
                "(SELECT d.reason FROM ai_decisions d WHERE d.ticket_id = t.id ORDER BY d.id DESC LIMIT 1) AS reason");
    }

    @Test
    void aQueueRowOfATicketThatIsStillBeingAssessedMapsItsEmptyColumnsToNull() throws SQLException {
        triage.waitingAll();
        ResultSet row = rowOfNulls();
        when(row.getLong("id")).thenReturn(9L);
        when(row.getString("priority")).thenReturn("PENDING");
        when(row.getString("building")).thenReturn("Block A");
        when(row.getString("location_name")).thenReturn("Computer Lab 2");

        QueueRowData data = (QueueRowData) queryWithoutArguments().mapper().mapRow(row, 0);

        assertThat(data.priorityScore()).isNull();
        assertThat(data.dangerNow()).isNull();
        assertThat(data.assigneeId()).isNull();
        assertThat(data.incidentId()).isNull();
        assertThat(data.reason()).isNull();
        assertThat(data.locationLabel()).isEqualTo("Block A - Computer Lab 2");
    }

    // ---- JdbcAiDecisionDao ----

    @Test
    void aDecisionIsInsertedWithItsEightValuesInTheOrderOfTheColumns() {
        decisions.insert(7, "CRITICAL", 90, "Rules: category weight 65", true, false, "RULES", null);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(7L, "CRITICAL", 90, "Rules: category weight 65", true, false,
                "RULES", null);
        assertThat(sent.sql())
                .contains("INSERT INTO ai_decisions (ticket_id, priority, score, reason, danger_now, "
                        + "sole_access_lost, source, model)")
                .contains("VALUES (?, ?, ?, ?, ?, ?, ?, ?)");
    }

    @Test
    void theReasonIsCutToTwoHundredCharactersAndTheModelToSixty() {
        decisions.insert(7, "HIGH", 70, "r".repeat(300), null, null, "AI", "m".repeat(80));

        Object[] args = update().args();
        assertThat((String) args[3]).hasSize(200);
        assertThat(args[4]).isNull();
        assertThat(args[5]).isNull();
        assertThat((String) args[7]).hasSize(60);
    }

    @Test
    void cuttingNeverSplitsACharacterThatTakesTwoUnits() {
        // 199 letters and then a character outside the basic plane: 200 characters for the database.
        String withPair = "a".repeat(199) + "😀" + "tail";

        String cut = JdbcAiDecisionDao.cut(withPair, 200);

        assertThat(cut).isEqualTo("a".repeat(199) + "😀");
        assertThat(cut.codePointCount(0, cut.length())).isEqualTo(200);
        assertThat(JdbcAiDecisionDao.cut("short", 200)).isEqualTo("short");
        assertThat(JdbcAiDecisionDao.cut(null, 200)).isNull();
    }

    @Test
    void aMissingReasonIsStoredAsAnEmptyOneBecauseTheColumnIsNotNull() {
        decisions.insert(7, "HIGH", 70, null, false, false, "RULES", null);

        assertThat(update().args()[3]).isEqualTo("");
    }

    @Test
    void theDecisionsOfATicketAreReadNewestFirstWithABoundLimit() throws SQLException {
        decisions.findByTicket(7, 10);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L, 10);
        assertThat(sent.sql()).contains("FROM ai_decisions WHERE ticket_id = ? ORDER BY id DESC LIMIT ?");
        mapperReadsOnlySelectedColumns(sent, "FROM ai_decisions");
    }

    @Test
    void aDecisionWithoutTheTwoAnswersMapsThemToNull() throws SQLException {
        decisions.findByTicket(7, 10);
        ResultSet row = rowOfNulls();
        when(row.getString("source")).thenReturn("ADMIN");

        AiDecision decision = (AiDecision) query().mapper().mapRow(row, 0);

        assertThat(decision.dangerNow()).isNull();
        assertThat(decision.soleAccessLost()).isNull();
        assertThat(decision.model()).isNull();
        assertThat(decision.source()).isEqualTo("ADMIN");
    }

    // ---- JdbcAiActionDao ----

    @Test
    void theNewestProposalsAreReadWithABoundLimitAndWithoutThePayload() throws SQLException {
        actions.findRecent(100);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(100);
        assertThat(sent.sql())
                .contains("FROM ai_actions a JOIN tickets t ON t.id = a.ticket_id "
                        + "LEFT JOIN users u ON u.id = a.approved_by")
                .contains("ORDER BY a.proposed_at DESC, a.id DESC LIMIT ?")
                .contains("t.reporter_id, t.assignee_id, t.status AS ticket_status");
        // The payload is never read in Phase 1, and neither is any ticket text.
        assertThat(sent.sql()).doesNotContain("payload").doesNotContain("t.title")
                .doesNotContain("description");
        mapperReadsOnlySelectedColumns(sent, "FROM ai_actions a");
    }

    @Test
    void aProposalNobodyDecidedYetMapsItsEmptyColumnsToNull() throws SQLException {
        actions.findRecent(100);
        ResultSet row = mock(ResultSet.class);
        when(row.wasNull()).thenReturn(true);
        when(row.getLong("id")).thenReturn(4L);
        when(row.getString("status")).thenReturn("PENDING");
        when(row.getTimestamp("proposed_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:00:00"));
        when(row.getTimestamp("expires_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:10:00"));

        AiActionRecord record = (AiActionRecord) query().mapper().mapRow(row, 0);

        assertThat(record.id()).isEqualTo(4);
        assertThat(record.decidedAt()).isNull();
        assertThat(record.executedAt()).isNull();
        assertThat(record.approvedByName()).isNull();
        assertThat(record.assigneeId()).isNull();
        assertThat(record.channel()).isNull();
    }

    // ---- what the triage package never does (SR-4, SR-2) ----

    /** Every SQL statement written in the triage package: the text blocks and the one-line constants. */
    private static List<String> triageSql() throws IOException {
        Pattern textBlock = Pattern.compile("\"\"\"(.*?)\"\"\"", Pattern.DOTALL);
        Pattern oneLine = Pattern.compile("\"((?:SELECT|INSERT|UPDATE|DELETE|REPLACE|TRUNCATE|DROP|ALTER)\\b[^\"]*)\"");
        List<String> statements = new ArrayList<>();
        try (Stream<Path> files = Files.walk(TRIAGE_SOURCES)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String source = Files.readString(file);
                for (Pattern pattern : List.of(textBlock, oneLine)) {
                    Matcher sql = pattern.matcher(source);
                    while (sql.find()) {
                        String statement = sql.group(1).strip().toUpperCase(Locale.ROOT);
                        if (statement.matches("(?s)^(SELECT|INSERT|UPDATE|DELETE|REPLACE|TRUNCATE|DROP|ALTER)\\b.*")) {
                            statements.add(statement);
                        }
                    }
                }
            }
        }
        return statements;
    }

    @Test
    void nothingInTheTriagePackageDeletesARowOrChangesAHistoryTable() throws IOException {
        List<String> statements = triageSql();

        assertThat(statements).as("the SQL constants were found").hasSizeGreaterThanOrEqualTo(13);
        for (String sql : statements) {
            assertThat(sql).as(sql).doesNotStartWith("DELETE").doesNotStartWith("TRUNCATE")
                    .doesNotStartWith("DROP").doesNotStartWith("ALTER").doesNotStartWith("REPLACE")
                    .doesNotContain("DELETE FROM");
            if (sql.startsWith("UPDATE")) {
                // Only tickets are ever updated; the history tables are append-only.
                assertThat(sql.split("\\s+")[1]).as(sql).isEqualTo("TICKETS");
                assertThat(sql).as(sql).doesNotContain("TICKET_STATUS_HISTORY").doesNotContain("AUDIT_LOG")
                        .doesNotContain("AI_DECISIONS").doesNotContain("AI_ACTIONS").doesNotContain("ESCALATIONS");
            }
            if (sql.startsWith("INSERT")) {
                // The only insert adds a decision; nothing here creates a proposal or changes one.
                assertThat(sql.split("\\s+")[2]).as(sql).isEqualTo("AI_DECISIONS");
            }
        }
    }

    @Test
    void noSourceFileInTheTriagePackageHoldsADeleteStatementOrBuildsSqlFromInput() throws IOException {
        try (Stream<Path> files = Files.walk(TRIAGE_SOURCES)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String source = Files.readString(file);
                assertThat(source.toUpperCase(Locale.ROOT)).as(file.toString()).doesNotContain("DELETE FROM");
                // No statement is put together with String.format or a formatted text block.
                assertThat(source).as(file.toString()).doesNotContain("String.format(\"SELECT")
                        .doesNotContain("String.format(\"UPDATE").doesNotContain(".formatted(");
            }
        }
    }

    @Test
    void everyUpdateOfATicketNamesTheStatusItExpects() throws IOException {
        // SR-2: an assessment, an override or an assignment that lost a race must match no row.
        int updates = 0;
        for (String sql : triageSql()) {
            if (sql.startsWith("UPDATE TICKETS")) {
                updates++;
                assertThat(sql.substring(sql.indexOf("WHERE"))).as(sql)
                        .containsPattern("STATUS (= 'OPEN'|IN \\('OPEN','IN_PROGRESS'\\))");
            }
        }
        assertThat(updates).as("assessment, urgency only, override and assignment").isEqualTo(4);
    }

    @Test
    void onlyTheJdbcClassesOfThePackageHoldSql() throws IOException {
        Pattern statement = Pattern.compile("\"\"\"\\s*(SELECT|INSERT|UPDATE)\\b|\"(SELECT|INSERT|UPDATE) ");
        try (Stream<Path> files = Files.walk(TRIAGE_SOURCES)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                if (statement.matcher(Files.readString(file)).find()) {
                    assertThat(file.getFileName().toString()).as("SQL lives in a DAO").startsWith("Jdbc");
                }
            }
        }
    }
}
