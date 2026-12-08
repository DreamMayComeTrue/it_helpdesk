package com.rootcause.fixdesk.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SqlParameterValue;

/**
 * No database is needed here. Each method of JdbcAuditQueryDao runs against a
 * mocked JdbcTemplate and the test looks at what it sent: the number of "?" must
 * equal the number of arguments, the arguments must be in the order of the "?",
 * every list must have a limit, and every column a row mapper reads must be in
 * the SELECT list. SQL syntax itself is only proven by running against MySQL.
 */
class AuditDaoArgumentsTest {

    private static final Path SOURCE = Path.of("src/main/java/com/rootcause/fixdesk/audit/JdbcAuditQueryDao.java");
    private static final Path MAIN_SOURCES = Path.of("src/main/java");
    private static final LocalDate FROM = LocalDate.of(2026, 11, 9);
    private static final LocalDate TO = LocalDate.of(2026, 12, 8);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcAuditQueryDao dao = new JdbcAuditQueryDao(jdbc);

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

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<RowMapper<Object>> mapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(RowMapper.class);
    }

    /**
     * Runs the row mapper on an empty row and checks that every column label it asks
     * for is in the SELECT list, so a renamed or forgotten column fails here.
     */
    private static Object mapperReadsOnlySelectedColumns(Sent sent) throws SQLException {
        List<String> labels = new ArrayList<>();
        ResultSet row = mock(ResultSet.class, invocation -> {
            if (invocation.getArguments().length >= 1 && invocation.getArgument(0) instanceof String label) {
                labels.add(label);
            }
            if (invocation.getMethod().getReturnType() == Timestamp.class) {
                return Timestamp.valueOf("2026-12-01 09:00:00");
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });

        Object mapped = sent.mapper().mapRow(row, 0);

        assertThat(sent.sql()).contains("FROM ");
        String selectList = sent.sql().substring(0, sent.sql().indexOf("FROM "));
        assertThat(labels).isNotEmpty();
        for (String label : labels) {
            assertThat(selectList).as("SELECT list has " + label).containsPattern("\\b" + label + "\\b");
        }
        return mapped;
    }

    private static AuditFilter everyFilter() {
        return new AuditFilter(20L, false, "LOGIN_FAILED", "USER", 7L, FROM, TO, 3, 25, true, List.of());
    }

    private static AuditFilter noFilter() {
        return new AuditFilter(null, false, null, null, null, FROM, TO, 1, 50, false, List.of());
    }

    private static Object valueOf(Object arg) {
        assertThat(arg).isInstanceOf(SqlParameterValue.class);
        return ((SqlParameterValue) arg).getValue();
    }

    private static int typeOf(Object arg) {
        assertThat(arg).isInstanceOf(SqlParameterValue.class);
        return ((SqlParameterValue) arg).getSqlType();
    }

    // ---- the search ----

    @Test
    void theSearchSends14ArgumentsInTheOrderOfThePlaceholders() throws SQLException {
        dao.search(everyFilter(), 26, 50);

        Sent sent = query();
        Object[] args = sent.args();
        assertThat(args).hasSize(14);
        // The range: from the first moment of the first day to the first moment after the last.
        assertThat(args[0]).isEqualTo(Timestamp.valueOf(LocalDateTime.of(2026, 11, 9, 0, 0)));
        assertThat(args[1]).isEqualTo(Timestamp.valueOf(LocalDateTime.of(2026, 12, 9, 0, 0)));
        // Each optional filter twice: once for "? IS NULL", once for the comparison.
        assertThat(valueOf(args[2])).isEqualTo(20L);
        assertThat(valueOf(args[3])).isEqualTo(20L);
        assertThat(args[4]).isEqualTo(false);
        assertThat(valueOf(args[5])).isEqualTo("LOGIN_FAILED");
        assertThat(valueOf(args[6])).isEqualTo("LOGIN_FAILED");
        assertThat(valueOf(args[7])).isEqualTo("USER");
        assertThat(valueOf(args[8])).isEqualTo("USER");
        assertThat(valueOf(args[9])).isEqualTo(7L);
        assertThat(valueOf(args[10])).isEqualTo(7L);
        assertThat(args[11]).isEqualTo(true);
        // The limit, then the offset.
        assertThat(args[12]).isEqualTo(26);
        assertThat(args[13]).isEqualTo(50);
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(AuditRow.class);
    }

    @Test
    void thePlaceholdersOfTheSearchAreInTheSameOrderAsItsArguments() {
        dao.search(everyFilter(), 26, 50);

        String sql = query().sql().replaceAll("\\s+", " ");
        // Cut at every "?": the text before each one says what that argument is compared with.
        String[] before = sql.split("\\?", -1);
        assertThat(before).hasSize(15);
        assertThat(before[0]).endsWith("WHERE a.created_at >= ");
        assertThat(before[1]).isEqualTo(" AND a.created_at < ");
        assertThat(before[2]).isEqualTo(" AND (");
        assertThat(before[3]).isEqualTo(" IS NULL OR a.actor_id = ");
        assertThat(before[4]).isEqualTo(") AND (");
        assertThat(before[5]).isEqualTo(" = FALSE OR a.actor_id IS NULL) AND (");
        assertThat(before[6]).isEqualTo(" IS NULL OR a.action = ");
        assertThat(before[7]).isEqualTo(") AND (");
        assertThat(before[8]).isEqualTo(" IS NULL OR a.entity_type = ");
        assertThat(before[9]).isEqualTo(") AND (");
        assertThat(before[10]).isEqualTo(" IS NULL OR a.entity_id = ");
        assertThat(before[11]).isEqualTo(") AND (");
        assertThat(before[12]).startsWith(" = FALSE OR a.action IN ('ACCESS_DENIED',")
                .endsWith(") ORDER BY a.created_at DESC, a.id DESC LIMIT ");
        assertThat(before[13]).isEqualTo(" OFFSET ");
        assertThat(before[14]).isBlank();
    }

    @Test
    void theSearchIsNewestFirstWithABoundLimitAndOffset() {
        dao.search(noFilter(), 51, 0);

        Sent sent = query();
        assertThat(sent.sql()).contains("ORDER BY a.created_at DESC, a.id DESC").contains("LIMIT ? OFFSET ?")
                .contains("FROM audit_log a LEFT JOIN users u ON u.id = a.actor_id")
                .contains("WHERE a.created_at >= ? AND a.created_at < ?");
        assertThat(sent.args()[12]).isEqualTo(51);
        assertThat(sent.args()[13]).isEqualTo(0);
        // The index of schema.sql that the range and the order use.
        assertThat(schema()).contains("INDEX idx_audit_created (created_at)");
    }

    @Test
    void aFilterThatIsNotSetIsBoundAsANullWithItsType() {
        dao.search(noFilter(), 51, 0);

        Object[] args = query().args();
        assertThat(args).hasSize(14);
        for (int at : List.of(2, 3, 9, 10)) {
            assertThat(valueOf(args[at])).as("argument " + at).isNull();
            assertThat(typeOf(args[at])).as("type of argument " + at).isEqualTo(Types.BIGINT);
        }
        for (int at : List.of(5, 6, 7, 8)) {
            assertThat(valueOf(args[at])).as("argument " + at).isNull();
            assertThat(typeOf(args[at])).as("type of argument " + at).isEqualTo(Types.VARCHAR);
        }
        assertThat(args[4]).isEqualTo(false);
        assertThat(args[11]).isEqualTo(false);
        // No argument is a bare null: JdbcTemplate would have to guess its type.
        assertThat(args).doesNotContainNull();
    }

    @Test
    void theSystemFilterIsABoundBoolean() {
        dao.search(new AuditFilter(null, true, null, null, null, FROM, TO, 1, 50, false, List.of()), 51, 0);

        Sent sent = query();
        assertThat(sent.args()[4]).isEqualTo(true);
        assertThat(valueOf(sent.args()[2])).isNull();
        assertThat(sent.sql()).contains("(? = FALSE OR a.actor_id IS NULL)");
    }

    @Test
    void aFilterValueIsOnlyEverABoundParameter() {
        String hostile = "X' OR '1'='1'; DROP TABLE audit_log; --";

        // The record can be built without the checks of parse: the DAO still only binds.
        dao.search(new AuditFilter(1L, false, hostile, hostile, 1L, FROM, TO, 1, 50, false, List.of()), 51, 0);

        Sent sent = query();
        assertThat(sent.sql()).doesNotContain("DROP").doesNotContain(hostile).doesNotContain("1'='1");
        assertThat(valueOf(sent.args()[5])).isEqualTo(hostile);
        assertThat(valueOf(sent.args()[7])).isEqualTo(hostile);
    }

    @Test
    void theSqlOfTheSearchIsTheSameWhateverTheFilters() {
        dao.search(everyFilter(), 26, 50);
        dao.search(noFilter(), 51, 0);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<RowMapper<Object>> mapper = mapperCaptor();
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, org.mockito.Mockito.times(2)).query(sql.capture(), mapper.capture(), args.capture());
        // One constant: no filter adds, removes or reorders a piece of it.
        assertThat(sql.getAllValues().get(0)).isEqualTo(sql.getAllValues().get(1));
    }

    @Test
    void theSecurityEventsAreAFixedListOfActionsTheApplicationWrites() throws IOException {
        dao.search(noFilter(), 51, 0);

        String sql = query().sql();
        Matcher list = Pattern.compile("a\\.action IN \\(([^)]*)\\)").matcher(sql);
        assertThat(list.find()).isTrue();
        List<String> actions = new ArrayList<>();
        for (String quoted : list.group(1).split(",")) {
            actions.add(quoted.strip().replace("'", ""));
        }
        assertThat(actions).containsExactly("ACCESS_DENIED", "CSRF_REJECTED", "LOGIN_SUCCESS", "LOGIN_FAILED",
                "LOGIN_LOCKED", "LOGOUT", "PASSWORD_CHANGED", "PASSWORD_CHANGE_FAILED", "PASSWORD_CHANGE_LOCKED",
                "VOICE_PIN_SET_FAILED", "VOICE_PIN_SET_LOCKED", "TICKET_ACCESS_DENIED", "KB_ACCESS_DENIED",
                "ALERT_ACCESS_DENIED", "NOTIFICATION_READ_REFUSED", "ADMIN_PROTECTION_REFUSED",
                "USER_ROLE_CHANGED", "USER_CREATED", "USER_REGISTERED", "USER_UPDATED", "USER_DEACTIVATED",
                "USER_REACTIVATED", "VOICE_PIN_SET", "VOICE_PIN_CLEARED", "REPORT_EXPORTED", "ESCALATION_FAILED");
        assertThat(actions).doesNotHaveDuplicates();

        // Each of them is an action some class of the application really logs.
        String otherSources = mainSourcesWithoutTheDao();
        for (String action : actions) {
            assertThat(otherSources).as("the application logs " + action).contains("\"" + action + "\"");
        }
    }

    @Test
    void everyLoginAccountCredentialAndExportActionOfTheApplicationIsASecurityEvent() throws IOException {
        dao.search(noFilter(), 51, 0);
        String sql = query().sql();

        // Every action name in the main code about a login, an account, a credential or an export.
        Matcher logged = Pattern.compile("\"((?:USER|PASSWORD|VOICE_PIN|LOGIN|REPORT)_[A-Z_]+|LOGOUT)\"")
                .matcher(mainSourcesWithoutTheDao());
        Set<String> found = new TreeSet<>();
        while (logged.find()) {
            found.add(logged.group(1));
        }

        assertThat(found).contains("REPORT_EXPORTED", "USER_CREATED", "USER_REGISTERED", "USER_UPDATED",
                "USER_DEACTIVATED", "USER_REACTIVATED", "USER_ROLE_CHANGED", "VOICE_PIN_SET", "VOICE_PIN_CLEARED",
                "PASSWORD_CHANGED", "LOGIN_FAILED", "LOGOUT");
        for (String action : found) {
            assertThat(sql).as("the security events hold " + action).contains("'" + action + "'");
        }
        // An alert that could not be raised is one too.
        assertThat(sql).contains("'ESCALATION_FAILED'");
    }

    @Test
    void theSecurityEventsAreWrittenInTheStatementAndNeverBound() {
        dao.search(everyFilter(), 26, 50);

        Sent sent = query();
        // Fourteen arguments as before: the list adds no placeholder and no argument.
        assertThat(sent.args()).hasSize(14);
        assertThat(sent.args()[11]).isEqualTo(true);
        for (Object arg : sent.args()) {
            Object value = arg instanceof SqlParameterValue typed ? typed.getValue() : arg;
            assertThat(value).isNotIn("REPORT_EXPORTED", "USER_DEACTIVATED", "USER_ROLE_CHANGED", "ACCESS_DENIED");
        }
        assertThat(sent.sql()).containsPattern("\\(\\? = FALSE OR a\\.action IN \\('ACCESS_DENIED',[A-Z_',\\s]*\\)\\)");
    }

    @Test
    void anAuditRowKeepsAMissingActorAndAMissingEntityAsNull() throws SQLException {
        dao.search(noFilter(), 51, 0);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(88L);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-08 09:15:30"));
        when(row.getString("action")).thenReturn("TICKET_ASSESSED");
        when(row.getString("detail")).thenReturn("priority=CRITICAL");
        // Every number of this row that may be missing is missing.
        when(row.wasNull()).thenReturn(true);

        AuditRow mapped = (AuditRow) sent.mapper().mapRow(row, 0);

        assertThat(mapped).isEqualTo(new AuditRow(88, LocalDateTime.of(2026, 12, 8, 9, 15, 30), null, null, null,
                "TICKET_ASSESSED", null, null, "priority=CRITICAL", null));
        assertThat(mapped.ticketLink()).isFalse();
    }

    @Test
    void anAuditRowAboutATicketCarriesItsActorAndLinksToThatTicket() throws SQLException {
        dao.search(noFilter(), 51, 0);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(89L);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-08 09:16:00"));
        when(row.getLong("actor_id")).thenReturn(2L);
        when(row.getString("actor_name")).thenReturn("Farid Rahman");
        when(row.getString("actor_role")).thenReturn("TECHNICIAN");
        when(row.getString("action")).thenReturn("TICKET_STARTED");
        when(row.getString("entity_type")).thenReturn("TICKET");
        when(row.getLong("entity_id")).thenReturn(7L);
        when(row.getString("ip_address")).thenReturn("127.0.0.1");

        AuditRow mapped = (AuditRow) sent.mapper().mapRow(row, 0);

        assertThat(mapped).isEqualTo(new AuditRow(89, LocalDateTime.of(2026, 12, 8, 9, 16), 2L, "Farid Rahman",
                "TECHNICIAN", "TICKET_STARTED", "TICKET", 7L, null, "127.0.0.1"));
        assertThat(mapped.ticketLink()).isTrue();
    }

    // ---- the choices of the filters ----

    @Test
    void theActorsAreEveryUserByNameWithALimitAndWithoutTheEmail() throws SQLException {
        dao.actors(500);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(500);
        assertThat(sent.sql()).isEqualTo("SELECT id, name, role FROM users ORDER BY name, id LIMIT ?");
        assertThat(sent.sql()).doesNotContain("email").doesNotContain("password").doesNotContain("pin");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(ActorOption.class);
    }

    @Test
    void theActionsAreTheDistinctNamesOfTheLogWithALimit() throws SQLException {
        dao.actions(200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(200);
        assertThat(sent.sql()).isEqualTo("SELECT DISTINCT action FROM audit_log ORDER BY action LIMIT ?");
        ResultSet row = mock(ResultSet.class);
        when(row.getString("action")).thenReturn("LOGIN_FAILED");
        assertThat(sent.mapper().mapRow(row, 0)).isEqualTo("LOGIN_FAILED");
    }

    // ---- one ticket ----

    @Test
    void aTicketHeaderIsReadByItsId() throws SQLException {
        Optional<TicketHeader> none = dao.ticket(7);

        assertThat(none).isEmpty();
        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L);
        assertThat(sent.sql()).isEqualTo("SELECT id, title, status, priority, created_at FROM tickets WHERE id = ?");
        // The description, the reporter and the rating comment are not read.
        assertThat(sent.sql()).doesNotContain("description").doesNotContain("reporter").doesNotContain("comment");
        Object mapped = mapperReadsOnlySelectedColumns(sent);
        assertThat(mapped).isInstanceOf(TicketHeader.class);
        assertThat(((TicketHeader) mapped).createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    @Test
    void theAuditRowsOfATicketAreOldestFirstWithALimit() throws SQLException {
        dao.forTicket(7, 500);

        Sent sent = query();
        // The ticket, then the limit.
        assertThat(sent.args()).containsExactly(7L, 500);
        assertThat(sent.sql()).contains("WHERE a.entity_type = 'TICKET' AND a.entity_id = ?")
                .contains("ORDER BY a.created_at, a.id LIMIT ?").doesNotContain("DESC");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(AuditRow.class);
    }

    @Test
    void theDecisionsOfATicketAreOldestFirstWithALimit() throws SQLException {
        dao.decisions(104, 200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(104L, 200);
        assertThat(sent.sql()).contains("FROM ai_decisions WHERE ticket_id = ? ORDER BY created_at, id LIMIT ?");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(DecisionRow.class);
    }

    @Test
    void aDecisionKeepsAnAnswerThatWasNotWorkedOutAsNull() throws SQLException {
        dao.decisions(104, 200);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-08 09:00:00"));
        when(row.getString("priority")).thenReturn("HIGH");
        when(row.getInt("score")).thenReturn(75);
        when(row.getString("reason")).thenReturn("Raised by an admin");
        when(row.getString("source")).thenReturn("ADMIN");
        when(row.getObject("danger_now", Boolean.class)).thenReturn(null);
        when(row.getObject("sole_access_lost", Boolean.class)).thenReturn(Boolean.FALSE);

        DecisionRow mapped = (DecisionRow) sent.mapper().mapRow(row, 0);

        assertThat(mapped).isEqualTo(new DecisionRow(LocalDateTime.of(2026, 12, 8, 9, 0), "HIGH", 75,
                "Raised by an admin", "ADMIN", null, null, false));
    }

    @Test
    void theEscalationsOfATicketAreOldestFirstWithTheNamesOfThePeopleAndALimit() throws SQLException {
        dao.escalations(7, 200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L, 200);
        assertThat(sent.sql()).contains("LEFT JOIN users c ON c.id = e.contacted_id")
                .contains("LEFT JOIN users k ON k.id = e.acknowledged_by")
                .contains("WHERE e.ticket_id = ? ORDER BY e.sent_at, e.id LIMIT ?");
        Object mapped = mapperReadsOnlySelectedColumns(sent);
        assertThat(mapped).isInstanceOf(EscalationRow.class);
    }

    @Test
    void anEscalationNobodyAcknowledgedHasNoAcknowledgementTime() throws SQLException {
        dao.escalations(7, 200);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(3L);
        when(row.getString("level")).thenReturn("LIFE_SAFETY");
        when(row.getInt("step")).thenReturn(1);
        when(row.getString("channel")).thenReturn("IN_APP");
        when(row.getString("contacted_name")).thenReturn("Farid Rahman");
        when(row.getTimestamp("sent_at")).thenReturn(Timestamp.valueOf("2026-12-08 09:00:00"));

        EscalationRow mapped = (EscalationRow) sent.mapper().mapRow(row, 0);

        assertThat(mapped).isEqualTo(new EscalationRow(3, "LIFE_SAFETY", 1, "IN_APP", "Farid Rahman",
                LocalDateTime.of(2026, 12, 8, 9, 0), null, null));
    }

    @Test
    void theProposedActionsOfATicketAreOldestFirstWithALimitAndWithoutThePayload() throws SQLException {
        dao.aiActions(7, 200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(7L, 200);
        assertThat(sent.sql()).contains("LEFT JOIN users u ON u.id = x.approved_by")
                .contains("WHERE x.ticket_id = ? ORDER BY x.proposed_at, x.id LIMIT ?")
                .doesNotContain("payload");
        Object mapped = mapperReadsOnlySelectedColumns(sent);
        assertThat(mapped).isInstanceOf(AiActionRow.class);
    }

    @Test
    void aProposalThatStillWaitsHasNoDecisionAndNoExecutionTime() throws SQLException {
        dao.aiActions(7, 200);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(5L);
        when(row.getString("action_type")).thenReturn("ASSIGN");
        when(row.getString("status")).thenReturn("PENDING");
        when(row.getTimestamp("proposed_at")).thenReturn(Timestamp.valueOf("2026-12-08 09:00:00"));
        when(row.getTimestamp("expires_at")).thenReturn(Timestamp.valueOf("2026-12-08 09:10:00"));

        AiActionRow mapped = (AiActionRow) sent.mapper().mapRow(row, 0);

        assertThat(mapped).isEqualTo(new AiActionRow(5, "ASSIGN", "PENDING", null,
                LocalDateTime.of(2026, 12, 8, 9, 0), LocalDateTime.of(2026, 12, 8, 9, 10), null, null, null));
    }

    // ---- constants only ----

    @Test
    void everyStatementIsAConstantAndTheClassOnlyReads() throws IOException {
        String source = Files.readString(SOURCE);

        // Every statement is a constant: no "+" next to a quote, no String.format, no builder.
        assertThat(source).doesNotContain("\" +").doesNotContain("+ \"").doesNotContain("String.format")
                .doesNotContain("StringBuilder").doesNotContain(".formatted(").doesNotContain(".concat(");
        // And nothing writes: the log is only ever added to, through another class.
        assertThat(source).doesNotContain("INSERT").doesNotContain("UPDATE ").doesNotContain("DELETE")
                .doesNotContain("TRUNCATE").doesNotContain("DROP ").doesNotContain("jdbc.update")
                .doesNotContain("jdbc.execute").doesNotContain("jdbc.batchUpdate");
        List<String> statements = sqlConstants(source);
        assertThat(statements).hasSize(8);
        assertThat(statements).allSatisfy(sql -> assertThat(sql).startsWith("SELECT "));
    }

    @Test
    void everyListQueryHasABoundLimit() throws IOException {
        List<String> statements = sqlConstants(Files.readString(SOURCE));

        // All but the one that reads a single ticket by its primary key.
        List<String> lists = statements.stream().filter(sql -> !sql.endsWith("FROM tickets WHERE id = ?")).toList();
        assertThat(lists).hasSize(7);
        assertThat(lists).allSatisfy(sql -> assertThat(sql).contains("LIMIT ?"));
        assertThat(statements).allSatisfy(sql -> assertThat(sql).doesNotContainPattern("LIMIT \\d")
                .doesNotContainPattern("OFFSET \\d"));
    }

    @Test
    void everyColumnNamedInAStatementIsAColumnOfItsTable() throws IOException {
        String statements = String.join(" ", sqlConstants(Files.readString(SOURCE)));

        // The alias of each table in the statements, and the columns read through it.
        assertColumnsExist(statements, "a", "audit_log");
        assertColumnsExist(statements, "e", "escalations");
        assertColumnsExist(statements, "x", "ai_actions");
        for (String alias : List.of("u", "c", "k")) {
            assertColumnsExist(statements, alias, "users");
        }
        // The statements without an alias.
        String decisions = table("ai_decisions");
        for (String column : List.of("created_at", "priority", "score", "reason", "source", "model", "danger_now",
                "sole_access_lost", "ticket_id", "id")) {
            assertThat(decisions).as("ai_decisions has " + column).containsPattern("\\n\\s+" + column + "\\s");
        }
        String tickets = table("tickets");
        for (String column : List.of("id", "title", "status", "priority", "created_at")) {
            assertThat(tickets).as("tickets has " + column).containsPattern("\\n\\s+" + column + "\\s");
        }
        String users = table("users");
        for (String column : List.of("id", "name", "role")) {
            assertThat(users).as("users has " + column).containsPattern("\\n\\s+" + column + "\\s");
        }
    }

    // ---- helpers ----

    private static void assertColumnsExist(String statements, String alias, String tableName) {
        String definition = table(tableName);
        Matcher used = Pattern.compile("\\b" + alias + "\\.(\\w+)").matcher(statements);
        int found = 0;
        while (used.find()) {
            found++;
            assertThat(definition).as(tableName + " has " + used.group(1))
                    .containsPattern("\\n\\s+" + used.group(1) + "\\s");
        }
        assertThat(found).as("columns read through " + alias).isGreaterThan(0);
    }

    private static String schema() {
        try {
            return Files.readString(Path.of("src/main/resources/schema.sql"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String table(String name) {
        String schema = schema();
        int from = schema.indexOf("CREATE TABLE IF NOT EXISTS " + name + " (");
        assertThat(from).as("schema.sql has " + name).isGreaterThanOrEqualTo(0);
        return schema.substring(from, schema.indexOf("ENGINE=InnoDB", from));
    }

    /** Every Java source of the application except the DAO under test, as one text. */
    private static String mainSourcesWithoutTheDao() throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> walk = Files.walk(MAIN_SOURCES)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (!file.getFileName().toString().equals("JdbcAuditQueryDao.java")) {
                    all.append(Files.readString(file)).append('\n');
                }
            }
        }
        return all.toString();
    }

    /** The text of every "private static final String" constant of the DAO source file, on one line each. */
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
