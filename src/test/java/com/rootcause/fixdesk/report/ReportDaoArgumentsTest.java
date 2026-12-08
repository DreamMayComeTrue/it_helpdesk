package com.rootcause.fixdesk.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * No database is needed here. Each of the twelve methods of JdbcReportDao runs
 * against a mocked JdbcTemplate and the test looks at what it sent: the number of
 * "?" equals the number of arguments, the arguments are in the order of the "?",
 * the date range bounds every query, and every column a row mapper reads is in
 * the SELECT list. SQL syntax itself is only proven by running against MySQL.
 */
class ReportDaoArgumentsTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 9, 0, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 12, 9, 0, 0);
    private static final Timestamp FROM = Timestamp.valueOf(START);
    private static final Timestamp UNTIL = Timestamp.valueOf(END);
    private static final Path SOURCE = Path.of("src/main/java/com/rootcause/fixdesk/report/JdbcReportDao.java");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcReportDao dao = new JdbcReportDao(jdbc);

    /** What one DAO call handed to JdbcTemplate. */
    private record Sent(String sql, Object[] args, RowMapper<?> mapper) {

        Sent {
            assertThat(placeholders(sql)).as("placeholders in: " + sql).isEqualTo(args.length);
        }
    }

    private static int placeholders(String sql) {
        return (int) sql.chars().filter(c -> c == '?').count();
    }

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
     * Runs the row mapper on a row of defaults and checks that every column label it asks
     * for is in the SELECT list, so a renamed or forgotten column fails here.
     */
    private static Object mapperReadsOnlySelectedColumns(Sent sent) throws SQLException {
        List<String> labels = new ArrayList<>();
        ResultSet row = mock(ResultSet.class, invocation -> {
            if (invocation.getArguments().length == 1 && invocation.getArgument(0) instanceof String label) {
                labels.add(label);
            }
            Class<?> type = invocation.getMethod().getReturnType();
            if (type == Timestamp.class) {
                return Timestamp.valueOf("2026-12-01 09:00:00");
            }
            if (type == Date.class) {
                return Date.valueOf("2026-12-01");
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        });

        Object mapped = sent.mapper().mapRow(row, 0);

        String selectList = sent.sql().split("\\bFROM\\b", 2)[0];
        assertThat(labels).isNotEmpty();
        for (String label : labels) {
            assertThat(selectList).as("SELECT list has " + label).containsPattern("\\b" + label + "\\b");
        }
        return mapped;
    }

    private static String oneLine(String sql) {
        return sql.trim().replaceAll("\\s+", " ");
    }

    // ---- the four grouped counts ----

    @Test
    void theStatusCountBindsTheRangeAndGroupsByStatus() throws SQLException {
        dao.statusCounts(START, END);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL);
        assertThat(oneLine(sent.sql())).isEqualTo("SELECT t.status AS k, COUNT(*) AS n FROM tickets t "
                + "WHERE t.created_at >= ? AND t.created_at < ? GROUP BY t.status");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(CountRow.class);
    }

    @Test
    void thePriorityCountBindsTheRangeAndGroupsByPriority() throws SQLException {
        dao.priorityCounts(START, END);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL);
        assertThat(oneLine(sent.sql())).isEqualTo("SELECT t.priority AS k, COUNT(*) AS n FROM tickets t "
                + "WHERE t.created_at >= ? AND t.created_at < ? GROUP BY t.priority");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(CountRow.class);
    }

    @Test
    void theSourceCountBindsTheRangeAndGroupsByThePrioritySource() throws SQLException {
        dao.sourceCounts(START, END);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL);
        assertThat(oneLine(sent.sql())).isEqualTo("SELECT t.priority_source AS k, COUNT(*) AS n FROM tickets t "
                + "WHERE t.created_at >= ? AND t.created_at < ? GROUP BY t.priority_source");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(CountRow.class);
    }

    @Test
    void aTechniciansStatusCountBindsTheAssigneeFirstThenTheRange() throws SQLException {
        dao.myStatusCounts(20, START, END);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L, FROM, UNTIL);
        assertThat(oneLine(sent.sql())).isEqualTo("SELECT t.status AS k, COUNT(*) AS n FROM tickets t "
                + "WHERE t.assignee_id = ? AND t.created_at >= ? AND t.created_at < ? GROUP BY t.status");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(CountRow.class);
    }

    @Test
    void aCountRowCarriesTheStoredValueAsKeyAndLabelAndNoColour() throws SQLException {
        dao.sourceCounts(START, END);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getString("k")).thenReturn("RULES");
        when(row.getLong("n")).thenReturn(16L);

        assertThat(sent.mapper().mapRow(row, 0)).isEqualTo(new CountRow("RULES", "RULES", 16, null));
        // A ticket that was not assessed yet has no source: the key stays null for the service.
        assertThat(sent.mapper().mapRow(mock(ResultSet.class), 0)).isEqualTo(new CountRow(null, null, 0, null));
    }

    @Test
    void theGroupedCountsWithoutALimitAreBoundedByTheChecksOfTheSchema() throws IOException {
        String schema = Files.readString(Path.of("src/main/resources/schema.sql"));

        // Five statuses, five priorities, three sources (and "none yet"): at most five rows each.
        assertThat(schema).contains("CHECK (status IN ('OPEN','IN_PROGRESS','RESOLVED','CLOSED','CANCELLED'))")
                .contains("CHECK (priority IN ('PENDING','LOW','MEDIUM','HIGH','CRITICAL'))")
                .contains("CHECK (priority_source IN ('AI','RULES','ADMIN'))");
        List<String> withoutLimit = sqlConstants(Files.readString(SOURCE)).stream()
                .filter(sql -> !sql.contains("LIMIT ?")).toList();
        // Those four, and the two means, which are one row each.
        assertThat(withoutLimit).hasSize(6);
        assertThat(withoutLimit).allSatisfy(sql -> assertThat(sql).matches(
                ".*(GROUP BY t\\.status|GROUP BY t\\.priority|GROUP BY t\\.priority_source|"
                        + "^SELECT AVG\\(t\\.rating\\) AS avg_rating, COUNT\\(t\\.rating\\) AS ratings FROM tickets t).*"));
    }

    // ---- lists with a limit ----

    @Test
    void theCategoryCountKeepsCategoriesWithoutTicketsAndBindsTheRangeInTheJoin() throws SQLException {
        dao.categoryCounts(START, END, 50);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL, 50);
        assertThat(oneLine(sent.sql())).isEqualTo("SELECT c.name AS k, COUNT(t.id) AS n FROM categories c "
                + "LEFT JOIN tickets t ON t.category_id = c.id AND t.created_at >= ? AND t.created_at < ? "
                + "GROUP BY c.id, c.name ORDER BY c.name, c.id LIMIT ?");
        // The range in a WHERE would drop every category without a ticket in it.
        assertThat(sent.sql()).doesNotContain("WHERE");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(CountRow.class);
    }

    @Test
    void ticketsCreatedPerDayBindTheRangeThenTheLimit() throws SQLException {
        dao.createdPerDay(START, END, 400);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL, 400);
        assertThat(oneLine(sent.sql())).isEqualTo("SELECT DATE(t.created_at) AS d, COUNT(*) AS n FROM tickets t "
                + "WHERE t.created_at >= ? AND t.created_at < ? GROUP BY DATE(t.created_at) ORDER BY d LIMIT ?");
        Object mapped = mapperReadsOnlySelectedColumns(sent);
        assertThat(mapped).isEqualTo(new DayCount(LocalDate.of(2026, 12, 1), 0));
    }

    @Test
    void resolutionsPerDayCountChangesToResolvedInTheRange() throws SQLException {
        dao.resolvedPerDay(START, END, 400);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL, 400);
        assertThat(oneLine(sent.sql())).isEqualTo(
                "SELECT DATE(h.changed_at) AS d, COUNT(*) AS n FROM ticket_status_history h "
                        + "WHERE h.to_status = 'RESOLVED' AND h.changed_at >= ? AND h.changed_at < ? "
                        + "GROUP BY DATE(h.changed_at) ORDER BY d LIMIT ?");
        // Everybody's resolutions: no person is named.
        assertThat(sent.sql()).doesNotContain("changed_by");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(DayCount.class);
    }

    @Test
    void aTechniciansResolutionsPerDayBindThePersonFirst() throws SQLException {
        dao.myResolvedPerDay(20, START, END, 400);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L, FROM, UNTIL, 400);
        assertThat(oneLine(sent.sql())).isEqualTo(
                "SELECT DATE(h.changed_at) AS d, COUNT(*) AS n FROM ticket_status_history h "
                        + "WHERE h.to_status = 'RESOLVED' AND h.changed_by = ? AND h.changed_at >= ? "
                        + "AND h.changed_at < ? GROUP BY DATE(h.changed_at) ORDER BY d LIMIT ?");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(DayCount.class);
    }

    @Test
    void theStaffListReadsTechniciansAndAdminsWhoHoldTicketsWithALimit() throws SQLException {
        dao.staff(START, END, 200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL, 200);
        assertThat(oneLine(sent.sql()))
                .contains("LEFT JOIN tickets t ON t.assignee_id = u.id AND t.created_at >= ? AND t.created_at < ?")
                .contains("WHERE u.role IN ('TECHNICIAN','ADMIN')")
                .contains("COALESCE(SUM(t.status IN ('OPEN','IN_PROGRESS')), 0) AS open_now")
                .contains("COALESCE(SUM(t.status IN ('RESOLVED','CLOSED')), 0) AS resolved")
                .contains("AVG(t.rating) AS avg_rating, COUNT(t.rating) AS ratings")
                .contains("GROUP BY u.id, u.name, u.role, u.active")
                .contains("HAVING u.role = 'TECHNICIAN' OR COUNT(t.id) > 0")
                .endsWith("ORDER BY u.name, u.id LIMIT ?");
        // Names and counts only: no email, no password hash, no PIN hash leaves the users table.
        assertThat(sent.sql()).doesNotContain("email").doesNotContain("password").doesNotContain("pin")
                .doesNotContain("USER'");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(StaffRow.class);
    }

    @Test
    void aStaffRowWithoutRatingsHasNoMean() throws SQLException {
        dao.staff(START, END, 200);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(20L);
        when(row.getString("name")).thenReturn("Farid");
        when(row.getString("role")).thenReturn("TECHNICIAN");
        when(row.getBoolean("active")).thenReturn(true);
        when(row.getLong("assigned")).thenReturn(4L);
        when(row.getLong("open_now")).thenReturn(1L);
        when(row.getLong("resolved")).thenReturn(3L);

        assertThat(sent.mapper().mapRow(row, 0))
                .isEqualTo(new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 1, 3, null, 0));

        when(row.getBigDecimal("avg_rating")).thenReturn(new BigDecimal("4.0000"));
        when(row.getLong("ratings")).thenReturn(2L);
        assertThat(sent.mapper().mapRow(row, 0))
                .isEqualTo(new StaffRow(20, "Farid", "TECHNICIAN", true, 4, 1, 3, 4.0, 2));
    }

    // ---- ratings ----

    @Test
    void theMeanRatingBindsTheRangeAndCountsRatedTicketsOnly() throws SQLException {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(new RatingSummary(3.6, 5)));

        RatingSummary rating = dao.rating(START, END);

        assertThat(rating).isEqualTo(new RatingSummary(3.6, 5));
        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL);
        assertThat(oneLine(sent.sql())).isEqualTo(
                "SELECT AVG(t.rating) AS avg_rating, COUNT(t.rating) AS ratings FROM tickets t "
                        + "WHERE t.created_at >= ? AND t.created_at < ? AND t.rating IS NOT NULL");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isEqualTo(new RatingSummary(null, 0));
    }

    @Test
    void aTechniciansMeanRatingBindsTheAssigneeFirst() throws SQLException {
        RatingSummary rating = dao.myRating(20, START, END);

        // The mocked template returned no row at all: still an answer, "no ratings".
        assertThat(rating).isEqualTo(new RatingSummary(null, 0));
        Sent sent = query();
        assertThat(sent.args()).containsExactly(20L, FROM, UNTIL);
        assertThat(oneLine(sent.sql())).isEqualTo(
                "SELECT AVG(t.rating) AS avg_rating, COUNT(t.rating) AS ratings FROM tickets t "
                        + "WHERE t.assignee_id = ? AND t.created_at >= ? AND t.created_at < ? "
                        + "AND t.rating IS NOT NULL");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(RatingSummary.class);
    }

    // ---- the export ----

    @Test
    void theExportListBindsTheRangeThenTheLimitOldestFirst() throws SQLException {
        dao.ticketsForExport(START, END, 5001);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(FROM, UNTIL, 5001);
        assertThat(oneLine(sent.sql()))
                .contains("FROM tickets t JOIN categories c ON c.id = t.category_id "
                        + "JOIN locations l ON l.id = t.location_id LEFT JOIN users a ON a.id = t.assignee_id")
                .contains("WHERE t.created_at >= ? AND t.created_at < ?")
                .endsWith("ORDER BY t.created_at, t.id LIMIT ?");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(TicketExportRow.class);
    }

    @Test
    void theExportLeavesOutTheReporterTheDescriptionAndEveryAddress() throws SQLException {
        dao.ticketsForExport(START, END, 5001);

        Sent sent = query();
        assertThat(sent.sql()).doesNotContain("reporter").doesNotContain("description")
                .doesNotContain("resolution_note").doesNotContain("rating_comment").doesNotContain("email")
                .doesNotContain("ip_address").doesNotContain("attachment").doesNotContain("audit_log");
    }

    @Test
    void anExportRowKeepsWhatIsMissingAsMissing() throws SQLException {
        dao.ticketsForExport(START, END, 5001);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(7L);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:30:00"));
        when(row.getString("title")).thenReturn("Lift stuck");
        when(row.getString("category")).thenReturn("Facilities / Access");
        when(row.getString("building")).thenReturn("Block A");
        when(row.getString("location")).thenReturn("Lift");
        when(row.getString("status")).thenReturn("OPEN");
        when(row.getString("priority")).thenReturn("PENDING");
        when(row.getString("urgency_level")).thenReturn("NONE");
        when(row.wasNull()).thenReturn(true);

        // No source yet, nobody assigned, not closed, not rated.
        assertThat(sent.mapper().mapRow(row, 0)).isEqualTo(new TicketExportRow(7,
                LocalDateTime.of(2026, 12, 1, 9, 30), "Lift stuck", "Facilities / Access", "Block A", "Lift", "OPEN",
                "PENDING", null, "NONE", null, null, null));

        when(row.getInt("rating")).thenReturn(4);
        when(row.wasNull()).thenReturn(false);
        assertThat(((TicketExportRow) sent.mapper().mapRow(row, 0)).rating()).isEqualTo(4);
    }

    // ---- every statement ----

    @Test
    void everyQueryThatIsForOnePersonNamesThatPersonAsABoundValue() throws IOException {
        List<String> mine = List.of(constant("MY_STATUS_COUNTS"), constant("MY_RESOLVED_PER_DAY"),
                constant("MY_RATING"));

        assertThat(mine).allSatisfy(sql -> assertThat(sql).containsPattern("(t\\.assignee_id|h\\.changed_by) = \\?"));
        assertThat(constant("MY_STATUS_COUNTS")).contains("t.assignee_id = ?");
        assertThat(constant("MY_RATING")).contains("t.assignee_id = ?");
        assertThat(constant("MY_RESOLVED_PER_DAY")).contains("h.changed_by = ?");
    }

    @Test
    void everyStatementIsBoundedByTheDateRange() throws IOException {
        List<String> statements = sqlConstants(Files.readString(SOURCE));

        assertThat(statements).hasSize(12);
        assertThat(statements).allSatisfy(sql -> assertThat(sql)
                .containsPattern("(t\\.created_at|h\\.changed_at) >= \\? AND (t\\.created_at|h\\.changed_at) < \\?"));
    }

    @Test
    void everyStatementOnlyReadsAndIsAConstant() throws IOException {
        String source = Files.readString(SOURCE);

        // Every statement is a constant: no "+" next to a quote, no String.format, no builder.
        assertThat(source).doesNotContain("\" +").doesNotContain("+ \"").doesNotContain("String.format")
                .doesNotContain("StringBuilder").doesNotContain(".formatted(").doesNotContain("jdbc.update")
                .doesNotContain("jdbc.execute").doesNotContain("jdbc.batchUpdate");
        assertThat(sqlConstants(source)).allSatisfy(sql -> assertThat(sql).startsWith("SELECT ")
                .doesNotContain("INSERT").doesNotContain("UPDATE").doesNotContain("DELETE").doesNotContain("DROP")
                .doesNotContain("TRUNCATE").doesNotContain(";").doesNotContain("--").doesNotContain("FOR UPDATE"));
    }

    @Test
    void aHostileDateCannotExistAndAHostileIdIsOnlyANumber() {
        // The DAO takes dates and numbers, never text: there is nothing to put a quote into.
        dao.myStatusCounts(Long.MAX_VALUE, START, END);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(Long.MAX_VALUE, FROM, UNTIL);
        assertThat(sent.sql()).doesNotContain(Long.toString(Long.MAX_VALUE));
    }

    @Test
    void everyColumnNamedInAStatementIsAColumnOfTheSchema() throws IOException {
        String all = String.join(" ", sqlConstants(Files.readString(SOURCE)));

        columnsExist(all, "t", table("tickets"));
        columnsExist(all, "h", table("ticket_status_history"));
        columnsExist(all, "u", table("users"));
        columnsExist(all, "a", table("users"));
        columnsExist(all, "c", table("categories"));
        columnsExist(all, "l", table("locations"));
    }

    // ---- helpers ----

    private static void columnsExist(String sql, String alias, String table) {
        Matcher used = Pattern.compile("\\b" + alias + "\\.(\\w+)").matcher(sql);
        int found = 0;
        while (used.find()) {
            found++;
            assertThat(table).as(alias + "." + used.group(1)).containsPattern("\\b" + used.group(1) + "\\b");
        }
        assertThat(found).as("columns read through " + alias).isGreaterThan(0);
    }

    private static String table(String name) throws IOException {
        String schema = Files.readString(Path.of("src/main/resources/schema.sql"));
        int from = schema.indexOf("CREATE TABLE IF NOT EXISTS " + name + " (");
        assertThat(from).as("schema has " + name).isGreaterThanOrEqualTo(0);
        return schema.substring(from, schema.indexOf("ENGINE=InnoDB", from));
    }

    private static String constant(String name) throws IOException {
        Matcher constant = Pattern.compile("private static final String " + name + " =\\s*\"\"\"(.*?)\"\"\";",
                Pattern.DOTALL).matcher(Files.readString(SOURCE));
        assertThat(constant.find()).as("constant " + name).isTrue();
        return oneLine(constant.group(1));
    }

    /** The text of every "private static final String" constant of the DAO source file, on one line each. */
    private static List<String> sqlConstants(String source) {
        List<String> statements = new ArrayList<>();
        Matcher constant = Pattern.compile(
                "private static final String \\w+ =\\s*(\"\"\"(.*?)\"\"\"|\"([^\"]*)\");", Pattern.DOTALL)
                .matcher(source);
        while (constant.find()) {
            String text = constant.group(2) != null ? constant.group(2) : constant.group(3);
            statements.add(oneLine(text));
        }
        return statements;
    }
}
