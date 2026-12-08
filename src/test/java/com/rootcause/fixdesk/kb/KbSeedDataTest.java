package com.rootcause.fixdesk.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/**
 * The knowledge-base rows of data.sql, read as text: no database is needed. The
 * INSERT must fit the kb_articles table of schema.sql, point at categories and
 * staff that the same file seeds, and survive the way Spring cuts the script into
 * statements. Whether MySQL accepts it is only proven by starting the application.
 */
class KbSeedDataTest {

    private static final Path DATA = Path.of("src/main/resources/data.sql");
    private static final Path SCHEMA = Path.of("src/main/resources/schema.sql");
    private static final String RERUNNABLE = "ON DUPLICATE KEY UPDATE id = id";

    /** One value of a VALUES row: a quoted string with its text, or anything else as it is written. */
    private record Value(String text, boolean quoted) {
    }

    /** One INSERT of data.sql. */
    private record Insert(String table, List<String> columns, List<List<Value>> rows) {

        Value value(int row, String column) {
            int at = columns.indexOf(column);
            assertThat(at).as(table + " has a column " + column).isGreaterThanOrEqualTo(0);
            return rows.get(row).get(at);
        }

        long number(int row, String column) {
            Value value = value(row, column);
            assertThat(value.quoted()).as(column + " is a number").isFalse();
            return Long.parseLong(value.text());
        }

        String text(int row, String column) {
            Value value = value(row, column);
            assertThat(value.quoted()).as(column + " is a quoted string").isTrue();
            return value.text();
        }
    }

    // ---- reading the file ----

    private static String withoutCommentLines(String script) {
        StringBuilder kept = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (!line.stripLeading().startsWith("--")) {
                kept.append(line).append('\n');
            }
        }
        return kept.toString();
    }

    private static Map<String, Insert> inserts() throws IOException {
        String script = withoutCommentLines(Files.readString(DATA));
        Map<String, Insert> found = new LinkedHashMap<>();
        Matcher insert = Pattern.compile(
                "INSERT INTO (\\w+)\\s*\\(([^)]*)\\)\\s*VALUES(.*?)" + RERUNNABLE + ";", Pattern.DOTALL)
                .matcher(script);
        while (insert.find()) {
            List<String> columns = new ArrayList<>();
            for (String column : insert.group(2).split(",")) {
                columns.add(column.strip());
            }
            found.put(insert.group(1), new Insert(insert.group(1), columns, rows(insert.group(3))));
        }
        return found;
    }

    private static Insert kb() throws IOException {
        Insert insert = inserts().get("kb_articles");
        assertThat(insert).as("data.sql seeds kb_articles").isNotNull();
        return insert;
    }

    /** Splits "(1, 'a', NOW() - INTERVAL 1 DAY), (2, ...)" into rows of values. A quote inside a string is written twice. */
    private static List<List<Value>> rows(String values) {
        List<List<Value>> rows = new ArrayList<>();
        List<Value> row = null;
        StringBuilder plain = new StringBuilder();
        Value quoted = null;
        int depth = 0;
        for (int i = 0; i < values.length(); i++) {
            char c = values.charAt(i);
            if (c == '\'') {
                assertThat(depth).as("a string outside a row").isEqualTo(1);
                assertThat(plain.toString().isBlank()).as("text before a string: " + plain).isTrue();
                StringBuilder literal = new StringBuilder();
                i++;
                while (true) {
                    assertThat(i).as("a string that never ends").isLessThan(values.length());
                    char d = values.charAt(i);
                    if (d == '\'') {
                        if (i + 1 < values.length() && values.charAt(i + 1) == '\'') {
                            literal.append('\'');
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    literal.append(d);
                    i++;
                }
                quoted = new Value(literal.toString(), true);
            } else if (c == '(' && depth++ == 0) {
                row = new ArrayList<>();
            } else if (c == ')' && --depth == 0) {
                row.add(finished(plain, quoted));
                rows.add(row);
                row = null;
                plain.setLength(0);
                quoted = null;
            } else if (c == ',' && depth == 1) {
                row.add(finished(plain, quoted));
                plain.setLength(0);
                quoted = null;
            } else if (depth >= 1) {
                plain.append(c);
            } else {
                assertThat(c == ',' || Character.isWhitespace(c)).as("text between two rows: " + c).isTrue();
            }
        }
        assertThat(depth).as("every bracket is closed").isZero();
        return rows;
    }

    private static Value finished(StringBuilder plain, Value quoted) {
        if (quoted != null) {
            assertThat(plain.toString().isBlank()).as("text after a string: " + plain).isTrue();
            return quoted;
        }
        return new Value(plain.toString().strip(), false);
    }

    private static String kbArticlesTable() throws IOException {
        String schema = Files.readString(SCHEMA);
        int from = schema.indexOf("CREATE TABLE IF NOT EXISTS kb_articles");
        assertThat(from).isGreaterThanOrEqualTo(0);
        return schema.substring(from, schema.indexOf("ENGINE=InnoDB", from));
    }

    // ---- the INSERT fits the table ----

    @Test
    void theParserReadsTheRowsThatWereAlreadyThere() throws IOException {
        Map<String, Insert> inserts = inserts();

        // The parser is trusted below, so it first has to read the older rows correctly.
        assertThat(inserts.keySet()).containsExactly("users", "categories", "locations", "tickets", "kb_articles");
        assertThat(inserts.get("users").rows()).hasSize(8);
        assertThat(inserts.get("categories").rows()).hasSize(7);
        assertThat(inserts.get("locations").rows()).hasSize(8);
        assertThat(inserts.get("tickets").rows()).hasSize(8);
        // A doubled quote is one quote of the text.
        assertThat(inserts.get("tickets").text(1, "description")).contains("next week's tutorial");
        assertThat(inserts.get("tickets").value(6, "created_at").text()).isEqualTo("NOW() - INTERVAL 3 MINUTE");
    }

    @Test
    void theColumnsAreColumnsOfTheTableAndTheKeyIsGiven() throws IOException {
        Insert kb = kb();
        String table = kbArticlesTable();

        assertThat(kb.columns()).containsExactly("id", "title", "body", "category_id", "author_id", "published",
                "created_at");
        for (String column : kb.columns()) {
            assertThat(table).as("kb_articles has " + column).containsPattern("\\n\\s+" + column + "\\s");
        }
        // Left to their defaults: nobody has viewed a seeded article, and none was edited.
        assertThat(kb.columns()).doesNotContain("view_count", "updated_at");
    }

    @Test
    void everyRowHasOneValuePerColumn() throws IOException {
        Insert kb = kb();

        assertThat(kb.rows()).hasSize(6);
        for (List<Value> row : kb.rows()) {
            assertThat(row).as("row " + row.get(0).text()).hasSize(kb.columns().size());
        }
    }

    @Test
    void theIdsAreFixedSoRunningTheScriptAgainChangesNothing() throws IOException {
        Insert kb = kb();

        for (int row = 0; row < 6; row++) {
            assertThat(kb.number(row, "id")).isEqualTo(row + 1);
        }
        // The statement ends the way every statement of the file does.
        String script = withoutCommentLines(Files.readString(DATA)).strip();
        assertThat(script).endsWith(RERUNNABLE + ";");
        assertThat(script.split("INSERT INTO ", -1).length - 1)
                .as("every INSERT is re-runnable").isEqualTo(script.split(Pattern.quote(RERUNNABLE), -1).length - 1);
    }

    @Test
    void theValuesHaveTheTypesOfTheirColumns() throws IOException {
        Insert kb = kb();

        for (int row = 0; row < 6; row++) {
            assertThat(kb.value(row, "title").quoted()).isTrue();
            assertThat(kb.value(row, "body").quoted()).isTrue();
            assertThat(kb.value(row, "category_id").text()).matches("\\d+");
            assertThat(kb.value(row, "author_id").text()).matches("\\d+");
            assertThat(kb.value(row, "published").text()).isIn("TRUE", "FALSE");
            assertThat(kb.value(row, "published").quoted()).isFalse();
            assertThat(kb.value(row, "created_at").text()).matches("NOW\\(\\) - INTERVAL \\d+ (DAY|HOUR|MINUTE)");
        }
    }

    // ---- the text ----

    @Test
    void noStringHoldsASemicolonAQuoteABackslashACommentMarkOrALineBreak() throws IOException {
        Insert kb = kb();

        for (int row = 0; row < 6; row++) {
            for (String column : List.of("title", "body")) {
                String text = kb.text(row, column);
                assertThat(text).as("article " + (row + 1) + " " + column)
                        // A semicolon ends a statement for a script runner that does not look at quotes.
                        .doesNotContain(";")
                        // No apostrophe to double, no backslash for MySQL to read as an escape.
                        .doesNotContain("'").doesNotContain("\\").doesNotContain("\"")
                        .doesNotContain("--").doesNotContain("/*").doesNotContain("#")
                        .doesNotContain("\n").doesNotContain("\r").doesNotContain("\t")
                        .isEqualTo(text.strip());
                assertThat(text.chars().allMatch(c -> c >= 32 && c < 127)).as("plain ASCII: " + text).isTrue();
            }
        }
    }

    @Test
    void theTextIsPlainWithNoMarkupNoAddressAndNoPhoneNumber() throws IOException {
        Insert kb = kb();

        for (int row = 0; row < 6; row++) {
            String text = kb.text(row, "title") + " " + kb.text(row, "body");
            assertThat(text).as("article " + (row + 1))
                    .doesNotContain("<").doesNotContain(">").doesNotContain("@")
                    .doesNotContainIgnoringCase("http").doesNotContainIgnoringCase("www.")
                    .doesNotContainPattern("\\d{4,}").doesNotContainPattern("\\d[\\d -]{6,}\\d");
        }
    }

    @Test
    void everyTitleAndTextFitsTheColumnAndTheLimitsOfTheArticleForm() throws IOException {
        Insert kb = kb();

        // So a seeded article can be opened in the edit form and saved again as it is.
        for (int row = 0; row < 6; row++) {
            assertThat(kb.text(row, "title").length()).as("title " + (row + 1))
                    .isBetween(KbArticleForm.TITLE_MIN, KbArticleForm.TITLE_MAX);
            assertThat(kb.text(row, "body").length()).as("body " + (row + 1))
                    .isBetween(KbArticleForm.BODY_MIN, KbArticleForm.BODY_MAX);
        }
        assertThat(kbArticlesTable()).contains("VARCHAR(" + KbArticleForm.TITLE_MAX + ")");
    }

    @Test
    void theSixArticlesAreTheOnesOfThePlan() throws IOException {
        Insert kb = kb();
        List<String> titles = new ArrayList<>();
        for (int row = 0; row < 6; row++) {
            titles.add(kb.text(row, "title"));
        }

        assertThat(titles).containsExactly(
                "Connect to the faculty Wi-Fi",
                "Projector shows no picture",
                "Reset your account password",
                "Print from your laptop to the Faculty Office printer",
                "Request software for a computer lab",
                "Lab PC will not start");
        assertThat(titles).doesNotHaveDuplicates();
    }

    // ---- what the rows point at ----

    @Test
    void everyArticleIsFiledUnderASeededCategoryOfTheRightName() throws IOException {
        Map<String, Insert> inserts = inserts();
        Insert kb = inserts.get("kb_articles");
        Insert categories = inserts.get("categories");
        Map<Long, String> names = new LinkedHashMap<>();
        for (int row = 0; row < categories.rows().size(); row++) {
            names.put(categories.number(row, "id"), categories.text(row, "name"));
        }

        List<String> filedUnder = new ArrayList<>();
        for (int row = 0; row < 6; row++) {
            long categoryId = kb.number(row, "category_id");
            assertThat(names).as("category of article " + (row + 1)).containsKey(categoryId);
            filedUnder.add(names.get(categoryId));
        }
        assertThat(filedUnder).containsExactly("Network", "Projector / AV", "Account", "Printer", "Software",
                "Lab PC");
    }

    @Test
    void everyArticleIsWrittenBySeededStaffAndNeverByAUser() throws IOException {
        Map<String, Insert> inserts = inserts();
        Insert kb = inserts.get("kb_articles");
        Insert users = inserts.get("users");
        Map<Long, String> names = new LinkedHashMap<>();
        Map<Long, String> roles = new LinkedHashMap<>();
        for (int row = 0; row < users.rows().size(); row++) {
            names.put(users.number(row, "id"), users.text(row, "name"));
            roles.put(users.number(row, "id"), users.text(row, "role"));
        }

        List<String> authors = new ArrayList<>();
        for (int row = 0; row < 6; row++) {
            long authorId = kb.number(row, "author_id");
            assertThat(roles.get(authorId)).as("role of the author of article " + (row + 1))
                    .isIn("TECHNICIAN", "ADMIN");
            authors.add(names.get(authorId));
        }
        assertThat(authors).containsExactly("Farid Rahman", "Farid Rahman", "Noraini Hassan", "Noraini Hassan",
                "Farid Rahman", "Tan Mei Ling");
    }

    @Test
    void fiveArticlesArePublishedAndTheLastIsADraftOfATechnician() throws IOException {
        Insert kb = kb();

        for (int row = 0; row < 5; row++) {
            assertThat(kb.value(row, "published").text()).as("article " + (row + 1)).isEqualTo("TRUE");
        }
        assertThat(kb.value(5, "published").text()).isEqualTo("FALSE");
        // Tan Mei Ling, a technician: she sees it on her manage list and cannot publish it.
        assertThat(kb.number(5, "author_id")).isEqualTo(3);
    }

    // ---- what a search of the seeded rows relies on ----

    @Test
    void theWifiArticleSpellsTheWordBothWays() throws IOException {
        Insert kb = kb();
        String text = kb.text(0, "title") + " " + kb.text(0, "body");

        // "Wi-Fi" is two words too short for the full-text index, found by LIKE; "WiFi" is one word of four.
        assertThat(text).contains("Wi-Fi").contains("WiFi");
        assertThat(KbQuery.of("Wi-Fi").fulltextUsable()).isFalse();
        assertThat(KbQuery.of("WiFi").fulltextUsable()).isTrue();
    }

    @Test
    void theSearchesOfTheWalkthroughHaveSomethingPublishedToFind() throws IOException {
        Insert kb = kb();
        List<String> published = new ArrayList<>();
        for (int row = 0; row < 5; row++) {
            published.add((kb.text(row, "title") + " " + kb.text(row, "body")).toLowerCase());
        }

        assertThat(published.get(3)).as("the printer article").contains("printer");
        // Two letters: the LIKE fallback, which must not need the draft "Lab PC will not start".
        assertThat(published).as("a published article mentions a PC").anyMatch(text -> text.contains("pc"));
        assertThat(published).anyMatch(text -> text.contains("wi-fi"));
        assertThat(published).noneMatch(text -> text.contains("zzzz"));
    }

    // ---- the script as Spring runs it ----

    @Test
    void springCutsTheScriptIntoFiveStatementsAndTheLastOneIsTheWholeKbInsert() throws IOException, SQLException {
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        // "No further result", so the script runner moves on to the next statement.
        when(statement.getUpdateCount()).thenReturn(-1);
        when(statement.getMoreResults()).thenReturn(false);

        // The same call spring.sql.init makes for data.sql, on a connection that only records.
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new FileSystemResource(DATA), StandardCharsets.UTF_8));

        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(statement, org.mockito.Mockito.times(5)).execute(sent.capture());
        List<String> statements = sent.getAllValues();
        assertThat(statements).extracting(sql -> sql.substring(0, sql.indexOf('(')).strip())
                .containsExactly("INSERT INTO users", "INSERT INTO categories", "INSERT INTO locations",
                        "INSERT INTO tickets", "INSERT INTO kb_articles");
        assertThat(statements).allSatisfy(sql -> assertThat(sql).endsWith(RERUNNABLE).doesNotContain("-- "));

        // Nothing of an article was cut off or left behind: every title and text arrives whole and quoted.
        String kbStatement = statements.get(4);
        Insert kb = kb();
        for (int row = 0; row < 6; row++) {
            assertThat(kbStatement).contains("'" + kb.text(row, "title") + "'")
                    .contains("'" + kb.text(row, "body") + "'");
        }
        assertThat(kbStatement.chars().filter(c -> c == '\'').count()).as("six titles and six texts, quoted")
                .isEqualTo(24);
    }
}
