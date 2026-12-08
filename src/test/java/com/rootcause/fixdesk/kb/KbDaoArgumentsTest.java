package com.rootcause.fixdesk.kb;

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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

/**
 * No database is needed here. Each method of JdbcKbDao runs against a mocked
 * JdbcTemplate and the test looks at what it sent: the number of "?" must equal
 * the number of arguments, the arguments must be in the order of the "?", the
 * guards must be in the SQL, and every column a row mapper reads must be in the
 * SELECT list. SQL syntax itself is only proven by running against MySQL.
 */
class KbDaoArgumentsTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 8, 10, 0);
    private static final Path SOURCE = Path.of("src/main/java/com/rootcause/fixdesk/kb/JdbcKbDao.java");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcKbDao dao = new JdbcKbDao(jdbc);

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
    private static Object mapperReadsOnlySelectedColumns(Sent sent) throws SQLException {
        String from = "FROM kb_articles a";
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

    // ---- the three searches: published only ----

    @Test
    void theFullTextSearchBindsTheSameTextTwiceInNaturalLanguageModeForPublishedArticles() throws SQLException {
        dao.search("printer lab", 20);

        Sent sent = query();
        // Once for the score, once for the filter, then the limit.
        assertThat(sent.args()).containsExactly("printer lab", "printer lab", 20);
        assertThat(sent.sql())
                .contains("MATCH(a.title, a.body) AGAINST (? IN NATURAL LANGUAGE MODE) AS score")
                .contains("WHERE a.published = TRUE AND MATCH(a.title, a.body) AGAINST (? IN NATURAL LANGUAGE MODE)")
                .contains("ORDER BY score DESC, a.id DESC LIMIT ?")
                .doesNotContain("BOOLEAN MODE").doesNotContain("QUERY EXPANSION").doesNotContain("LIKE");
        // The index of schema.sql is on exactly these two columns, in this order.
        assertThat(schema()).contains("FULLTEXT INDEX ft_kb (title, body)");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(KbSearchResult.class);
    }

    @Test
    void theSearchTextIsOnlyEverABoundParameter() {
        String hostile = "x') OR 1=1; DROP TABLE kb_articles; -- +\"a\" -b*";

        dao.search(hostile, 20);

        Sent sent = query();
        assertThat(sent.sql()).doesNotContain("DROP").doesNotContain(hostile).doesNotContain("1=1");
        assertThat(sent.args()).containsExactly(hostile, hostile, 20);
    }

    @Test
    void theLikeSearchBindsThePatternForTheTitleAndTheBodyWithAnExplicitEscapeForPublishedArticles()
            throws SQLException {
        dao.searchLike("%100!%%", 20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly("%100!%%", "%100!%%", 20);
        assertThat(sent.sql())
                .contains("WHERE a.published = TRUE AND (a.title LIKE ? ESCAPE '!' OR a.body LIKE ? ESCAPE '!')")
                .contains("ORDER BY a.title, a.id LIMIT ?")
                .doesNotContain("MATCH");
        // Every LIKE names its escape character, and no LIKE has its pattern written into the SQL.
        assertThat(count(sent.sql(), "LIKE ?")).isEqualTo(2);
        assertThat(count(sent.sql(), "LIKE ? ESCAPE '!'")).isEqualTo(2);
        assertThat(sent.sql()).doesNotContain("LIKE '").doesNotContain("%");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(KbSearchResult.class);
    }

    @Test
    void theEscapeCharacterOfTheSqlIsTheOneTheQueryEscapesWith() throws IOException {
        assertThat(KbQuery.LIKE_ESCAPE).isEqualTo('!');
        assertThat(Files.readString(SOURCE)).contains("ESCAPE '" + KbQuery.LIKE_ESCAPE + "'")
                .doesNotContain("ESCAPE '\\");
    }

    @Test
    void theMostViewedListIsPublishedArticlesOnlyWithALimit() throws SQLException {
        dao.latest(20);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(20);
        assertThat(sent.sql()).contains("WHERE a.published = TRUE ORDER BY a.view_count DESC, a.id DESC LIMIT ?");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(KbSearchResult.class);
    }

    @Test
    void aSearchResultCarriesOnlyTheStartOfTheBody() throws SQLException {
        dao.latest(20);

        Sent sent = query();
        // One character more than a preview shows: the extra one says that the body goes on.
        assertThat(sent.sql()).contains("LEFT(a.body, " + (KbSearchResult.SNIPPET_LENGTH + 1) + ") AS snippet")
                .doesNotContain(" a.body AS");
        ResultSet row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(4L);
        when(row.getString("title")).thenReturn("Print from your laptop");
        when(row.getString("snippet")).thenReturn("Connect your laptop first.");
        when(row.getString("category_name")).thenReturn("Printer");
        when(row.getInt("view_count")).thenReturn(7);
        assertThat(sent.mapper().mapRow(row, 0)).isEqualTo(
                new KbSearchResult(4, "Print from your laptop", "Connect your laptop first.", "Printer", 7));
    }

    @Test
    void everyStatementThatSearchesFiltersOnPublished() throws IOException {
        List<String> selects = sqlConstants(Files.readString(SOURCE)).stream()
                .filter(sql -> sql.contains("AS snippet")).toList();

        // The full-text search, the LIKE search and the most-viewed list.
        assertThat(selects).hasSize(3);
        assertThat(selects).allSatisfy(sql -> assertThat(sql).contains("WHERE a.published = TRUE")
                .contains("LIMIT ?"));
    }

    // ---- one article ----

    @Test
    void anArticleIsFoundByItsIdWithItsCategoryAndItsAuthor() throws SQLException {
        Optional<KbArticle> none = dao.findById(6);

        assertThat(none).isEmpty();
        Sent sent = query();
        assertThat(sent.args()).containsExactly(6L);
        assertThat(sent.sql()).contains("JOIN categories c ON c.id = a.category_id")
                .contains("JOIN users u ON u.id = a.author_id").contains("WHERE a.id = ?");
        Object mapped = mapperReadsOnlySelectedColumns(sent);
        assertThat(mapped).isInstanceOf(KbArticle.class);
        assertThat(((KbArticle) mapped).createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 9, 0));
    }

    @Test
    void anArticleThatWasNeverChangedHasNoUpdateTime() throws SQLException {
        dao.findById(6);
        Sent sent = query();
        ResultSet row = mock(ResultSet.class);
        when(row.getTimestamp("created_at")).thenReturn(Timestamp.valueOf("2026-12-01 09:00:00"));
        when(row.getBoolean("published")).thenReturn(true);

        KbArticle article = (KbArticle) sent.mapper().mapRow(row, 0);

        assertThat(article.updatedAt()).isNull();
        assertThat(article.published()).isTrue();
    }

    @Test
    void aViewIsCountedOnlyForAPublishedArticle() {
        dao.incrementViews(4);

        Sent sent = update();
        assertThat(sent.args()).containsExactly(4L);
        assertThat(sent.sql())
                .isEqualTo("UPDATE kb_articles SET view_count = view_count + 1 WHERE id = ? AND published = TRUE");
    }

    // ---- the manage lists ----

    @Test
    void theAdminListReadsEveryArticleDraftsFirstWithALimit() throws SQLException {
        dao.listAll(200);

        Sent sent = query();
        assertThat(sent.args()).containsExactly(200);
        assertThat(sent.sql()).contains("COALESCE(a.updated_at, a.created_at) AS last_changed")
                .contains("ORDER BY a.published, last_changed DESC, a.id DESC LIMIT ?")
                .doesNotContain("WHERE").doesNotContain("a.body");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(KbManageRow.class);
    }

    @Test
    void theTechnicianListReadsOnlyTheArticlesOfThatAuthor() throws SQLException {
        dao.listByAuthor(20, 200);

        Sent sent = query();
        // The author, then the limit.
        assertThat(sent.args()).containsExactly(20L, 200);
        assertThat(sent.sql()).contains("WHERE a.author_id = ?")
                .contains("ORDER BY a.published, last_changed DESC, a.id DESC LIMIT ?")
                .doesNotContain("a.body");
        assertThat(mapperReadsOnlySelectedColumns(sent)).isInstanceOf(KbManageRow.class);
    }

    // ---- writing ----

    @Test
    void anInsertSetsTheTitleTheTextTheCategoryAndTheAuthorAndAlwaysWritesADraft() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 7L);

        long id = dao.insert("Lab PC will not start", "Check the power cable first.", 3, 20);

        assertThat(id).isEqualTo(7L);
        String sql = preparedSql(connection);
        assertThat(sql).isEqualTo(
                "INSERT INTO kb_articles (title, body, category_id, author_id, published) VALUES (?, ?, ?, ?, FALSE)");
        // Four placeholders: the published flag is a constant and the view count is the column default.
        assertThat(placeholders(sql)).isEqualTo(4);
        assertThat(sql).doesNotContain("view_count").doesNotContain("TRUE");
        verify(statement).setString(1, "Lab PC will not start");
        verify(statement).setString(2, "Check the power cable first.");
        verify(statement).setLong(3, 3L);
        verify(statement).setLong(4, 20L);
        verifyNoMoreInteractions(statement);
    }

    @Test
    void articleTextIsOnlyEverABoundParameter() throws SQLException {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = insertGoesTo(connection, 8L);
        String hostile = "'); DROP TABLE kb_articles; --";

        dao.insert(hostile, hostile, 3, 20);

        assertThat(preparedSql(connection)).doesNotContain("DROP").doesNotContain(hostile);
        verify(statement).setString(1, hostile);
        verify(statement).setString(2, hostile);
    }

    @Test
    void anAdminsEditChangesTheTextAndTheCategoryAndLeavesThePublishedFlagAlone() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        int rows = dao.updateByAdmin(6, "New title", "A new text of twenty characters.", 1, AT);

        assertThat(rows).isEqualTo(1);
        Sent sent = update();
        assertThat(sent.args()).containsExactly("New title", "A new text of twenty characters.", 1L,
                Timestamp.valueOf(AT), 6L);
        assertThat(sent.sql()).isEqualTo(
                "UPDATE kb_articles SET title = ?, body = ?, category_id = ?, updated_at = ? WHERE id = ?");
        assertThat(sent.sql()).doesNotContain("published").doesNotContain("author_id")
                .doesNotContain("view_count");
    }

    @Test
    void aTechniciansEditMatchesOnlyTheirOwnArticleAndReturnsItToDraft() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        int rows = dao.updateByAuthor(6, 20, "New title", "A new text of twenty characters.", 1, AT);

        assertThat(rows).isEqualTo(1);
        Sent sent = update();
        // The values for SET, then the article and its author for the WHERE clause.
        assertThat(sent.args()).containsExactly("New title", "A new text of twenty characters.", 1L,
                Timestamp.valueOf(AT), 6L, 20L);
        assertThat(sent.sql()).contains("SET title = ?, body = ?, category_id = ?, published = FALSE, updated_at = ?")
                .contains("WHERE id = ? AND author_id = ?");
        // The author is only ever a condition: no statement moves an article to another author.
        assertThat(sent.sql()).doesNotContain("SET author_id").doesNotContain(", author_id =");
    }

    @Test
    void publishingMatchesOnlyADraftAndUnpublishingOnlyAPublishedArticle() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(dao.setPublished(6, true, AT)).isEqualTo(1);
        assertThat(dao.setPublished(6, false, AT)).isEqualTo(1);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(sql.capture(), args.capture());
        assertThat(sql.getAllValues()).containsOnly(
                "UPDATE kb_articles SET published = ?, updated_at = ? WHERE id = ? AND published = ?");
        // The new state, the time, the article, and the state it must be in now: the opposite one.
        assertThat(args.getAllValues().get(0)).containsExactly(true, Timestamp.valueOf(AT), 6L, false);
        assertThat(args.getAllValues().get(1)).containsExactly(false, Timestamp.valueOf(AT), 6L, true);
    }

    // ---- constants only ----

    @Test
    void noStatementIsBuiltByJoiningStringsAndNothingIsEverDeleted() throws IOException {
        String source = Files.readString(SOURCE);

        // Every statement is a constant: no "+" next to a quote, no String.format, no builder.
        assertThat(source).doesNotContain("\" +").doesNotContain("+ \"").doesNotContain("String.format")
                .doesNotContain("StringBuilder").doesNotContain(".formatted(").doesNotContain("DELETE")
                .doesNotContain("TRUNCATE").doesNotContain("DROP ").doesNotContain("BOOLEAN MODE");
        List<String> statements = sqlConstants(source);
        assertThat(statements).hasSize(11);
        assertThat(statements).noneMatch(sql -> sql.startsWith("DELETE"));
    }

    @Test
    void everyColumnNamedInAStatementIsAColumnOfTheSchema() throws IOException {
        String table = kbArticlesTable();

        for (String column : List.of("id", "title", "body", "category_id", "author_id", "published", "view_count",
                "created_at", "updated_at")) {
            assertThat(table).as("kb_articles has " + column).containsPattern("\\b" + column + "\\b");
        }
        // Every a.<column> the DAO writes is one of them.
        Matcher used = Pattern.compile("\\ba\\.(\\w+)").matcher(String.join(" ", sqlConstants(Files.readString(SOURCE))));
        while (used.find()) {
            assertThat(table).as("kb_articles has " + used.group(1)).containsPattern("\\b" + used.group(1) + "\\b");
        }
    }

    // ---- helpers ----

    private static String schema() {
        try {
            return Files.readString(Path.of("src/main/resources/schema.sql"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String kbArticlesTable() {
        String schema = schema();
        int from = schema.indexOf("CREATE TABLE IF NOT EXISTS kb_articles");
        assertThat(from).isGreaterThanOrEqualTo(0);
        return schema.substring(from, schema.indexOf("ENGINE=InnoDB", from));
    }

    private static int count(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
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
