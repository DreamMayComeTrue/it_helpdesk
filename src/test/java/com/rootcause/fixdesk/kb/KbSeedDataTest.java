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
 * The demo history that follows the articles (finished tickets, their status
 * changes and their priority decisions) is checked the same way at the end.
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

    /** Every INSERT of data.sql, in the order of the file. */
    private static List<Insert> allInserts() throws IOException {
        String script = withoutCommentLines(Files.readString(DATA));
        List<Insert> found = new ArrayList<>();
        Matcher insert = Pattern.compile(
                "INSERT INTO (\\w+)\\s*\\(([^)]*)\\)\\s*VALUES(.*?)" + RERUNNABLE + ";", Pattern.DOTALL)
                .matcher(script);
        while (insert.find()) {
            List<String> columns = new ArrayList<>();
            for (String column : insert.group(2).split(",")) {
                columns.add(column.strip());
            }
            found.add(new Insert(insert.group(1), columns, rows(insert.group(3))));
        }
        return found;
    }

    /**
     * The first INSERT of each table. The tickets table has a second one after the
     * articles (the demo history); it is read by {@link #history(String)}.
     */
    private static Map<String, Insert> inserts() throws IOException {
        Map<String, Insert> found = new LinkedHashMap<>();
        for (Insert insert : allInserts()) {
            found.putIfAbsent(insert.table(), insert);
        }
        return found;
    }

    /** An INSERT of the demo history: the last one of its table, written after the articles. */
    private static Insert history(String table) throws IOException {
        List<Insert> all = allInserts();
        int articles = -1;
        int found = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).table().equals("kb_articles")) {
                articles = i;
            }
            if (all.get(i).table().equals(table)) {
                found = i;
            }
        }
        assertThat(articles).as("data.sql seeds kb_articles").isGreaterThanOrEqualTo(0);
        assertThat(found).as("the demo history of " + table + " follows the articles").isGreaterThan(articles);
        return all.get(found);
    }

    private static String tableOf(String name) throws IOException {
        String schema = Files.readString(SCHEMA);
        int from = schema.indexOf("CREATE TABLE IF NOT EXISTS " + name + " (");
        assertThat(from).as("schema.sql has a table " + name).isGreaterThanOrEqualTo(0);
        return schema.substring(from, schema.indexOf("ENGINE=InnoDB", from));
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
        // "tickets" is the first INSERT of that table: the eight demo tickets, not the history after the articles.
        assertThat(inserts.keySet()).containsExactly("users", "categories", "locations", "tickets", "kb_articles",
                "ticket_status_history", "ai_decisions");
        assertThat(allInserts()).extracting(Insert::table).containsExactly("users", "categories", "locations",
                "tickets", "kb_articles", "tickets", "ticket_status_history", "ai_decisions");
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
    void springCutsTheScriptIntoEightStatementsAndTheFifthOneIsTheWholeKbInsert() throws IOException, SQLException {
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
        verify(statement, org.mockito.Mockito.times(8)).execute(sent.capture());
        List<String> statements = sent.getAllValues();
        // The three statements after the articles are the demo history.
        assertThat(statements).extracting(sql -> sql.substring(0, sql.indexOf('(')).strip())
                .containsExactly("INSERT INTO users", "INSERT INTO categories", "INSERT INTO locations",
                        "INSERT INTO tickets", "INSERT INTO kb_articles", "INSERT INTO tickets",
                        "INSERT INTO ticket_status_history", "INSERT INTO ai_decisions");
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

    // ---- the demo history that follows the articles ----

    private static final String FIXED = "Fixed on site.";

    /** The values of one column, as they are written; a quoted string gives its text. */
    private static List<String> column(Insert insert, String column) {
        List<String> values = new ArrayList<>();
        for (int row = 0; row < insert.rows().size(); row++) {
            values.add(insert.value(row, column).text());
        }
        return values;
    }

    /** id to the value of one column. */
    private static Map<Long, String> byId(Insert insert, String column) {
        Map<Long, String> values = new LinkedHashMap<>();
        for (int row = 0; row < insert.rows().size(); row++) {
            values.put(insert.number(row, "id"), insert.value(row, column).text());
        }
        return values;
    }

    private static Map<String, Long> counted(List<String> values) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String value : values) {
            counts.merge(value, 1L, Long::sum);
        }
        return counts;
    }

    @Test
    void theDemoHistoryFitsItsTablesAndEveryRowHasOneValuePerColumn() throws IOException {
        for (String table : List.of("tickets", "ticket_status_history", "ai_decisions")) {
            Insert insert = history(table);
            String definition = tableOf(table);

            assertThat(insert.columns()).as(table).doesNotHaveDuplicates().startsWith("id");
            for (String column : insert.columns()) {
                assertThat(definition).as(table + " has " + column).containsPattern("\\n\\s+" + column + "\\s");
            }
            for (List<Value> row : insert.rows()) {
                assertThat(row).as(table + " row " + row.get(0).text()).hasSize(insert.columns().size());
            }
        }
    }

    @Test
    void theDemoHistoryHasFixedIdsFrom101SoItNeverMeetsARowMadeWhileTryingTheSystem() throws IOException {
        assertThat(column(history("tickets"), "id"))
                .containsExactly("101", "102", "103", "104", "105", "106", "107", "108", "109");

        // Nine first rows, two more for each of the eight that were worked on, six closed, one cancelled.
        List<String> changes = column(history("ticket_status_history"), "id");
        assertThat(changes).hasSize(9 + 8 * 2 + 6 + 1).hasSize(32);
        for (int row = 0; row < changes.size(); row++) {
            assertThat(changes.get(row)).isEqualTo(String.valueOf(101 + row));
        }

        assertThat(column(history("ai_decisions"), "id"))
                .containsExactly("101", "102", "103", "104", "105", "106", "107", "108", "109", "110");
    }

    @Test
    void everyHistoryTicketPointsAtSeededRowsAndAtPeopleOfTheRightRole() throws IOException {
        Map<String, Insert> seeded = inserts();
        Map<Long, String> roles = byId(seeded.get("users"), "role");
        Insert tickets = history("tickets");

        for (int row = 0; row < tickets.rows().size(); row++) {
            long id = tickets.number(row, "id");
            assertThat(byId(seeded.get("categories"), "name")).as("category of " + id)
                    .containsKey(tickets.number(row, "category_id"));
            assertThat(byId(seeded.get("locations"), "name")).as("location of " + id)
                    .containsKey(tickets.number(row, "location_id"));
            // Only a user files a ticket, and only a technician works on one.
            assertThat(roles.get(tickets.number(row, "reporter_id"))).as("reporter of " + id).isEqualTo("USER");
            String assignee = tickets.value(row, "assignee_id").text();
            if (tickets.text(row, "status").equals("CANCELLED")) {
                assertThat(assignee).as("nobody took " + id).isEqualTo("NULL");
            } else {
                assertThat(roles.get(Long.parseLong(assignee))).as("assignee of " + id).isEqualTo("TECHNICIAN");
            }
        }
    }

    @Test
    void theHistoryTicketsAreFinishedSoNoAssessmentAndNoQueueEverTakesThem() throws IOException {
        Insert tickets = history("tickets");

        for (int row = 0; row < tickets.rows().size(); row++) {
            long id = tickets.number(row, "id");
            String status = tickets.text(row, "status");
            assertThat(status).as("status of " + id).isIn("CLOSED", "RESOLVED", "CANCELLED");
            // The sweep reads OPEN and IN_PROGRESS tickets that are PENDING or have no safety answers.
            assertThat(tickets.text(row, "priority")).as("priority of " + id).isIn("LOW", "MEDIUM", "HIGH");
            assertThat(tickets.number(row, "priority_score")).as("score of " + id).isBetween(0L, 100L);
            assertThat(tickets.text(row, "priority_source")).isIn("RULES", "ADMIN");
            assertThat(tickets.value(row, "form_in_danger").text()).isEqualTo("FALSE");
            assertThat(tickets.value(row, "form_has_alternative").text()).isEqualTo("TRUE");
            assertThat(tickets.text(row, "urgency_level")).isEqualTo("NONE");
            assertThat(tickets.value(row, "danger_now").text()).isEqualTo("FALSE");
            assertThat(tickets.value(row, "sole_access_lost").text()).isEqualTo("FALSE");

            String created = tickets.value(row, "created_at").text();
            assertThat(created).as("created_at of " + id).matches("NOW\\(\\) - INTERVAL \\d+ DAY");
            // Closed by the reporter four hours after it was resolved, a day after it was reported.
            assertThat(tickets.value(row, "closed_at").text()).as("closed_at of " + id).isEqualTo(
                    status.equals("CLOSED") ? created + " + INTERVAL 1 DAY + INTERVAL 4 HOUR" : "NULL");
            Value note = tickets.value(row, "resolution_note");
            if (status.equals("CANCELLED")) {
                assertThat(note.text()).as("note of " + id).isEqualTo("NULL");
                assertThat(note.quoted()).isFalse();
            } else {
                assertThat(note.text()).as("note of " + id).isEqualTo(FIXED);
                assertThat(note.quoted()).isTrue();
            }
            // Only a closed ticket is rated, from 1 to 5.
            String rating = tickets.value(row, "rating").text();
            if (!status.equals("CLOSED")) {
                assertThat(rating).as("rating of " + id).isEqualTo("NULL");
            } else if (!rating.equals("NULL")) {
                assertThat(Long.parseLong(rating)).as("rating of " + id).isBetween(1L, 5L);
            }
        }
    }

    @Test
    void theHistoryTextIsPlainAndTheDescriptionIsTheTitleWithAFullStop() throws IOException {
        Insert tickets = history("tickets");
        List<String> titles = column(tickets, "title");

        assertThat(titles).doesNotHaveDuplicates().containsExactly(
                "Projector flickers in Lecture Room 2",
                "Cannot log in to the student portal",
                "Lab PC shows a blue screen",
                "Wi-Fi slow in the Faculty Office",
                "Printer jams on every page",
                "Install Python in Computer Lab 3",
                "No sound from the speakers in Lecture Room 1",
                "Network port dead in Computer Lab 1",
                "New account for a visiting lecturer");
        for (int row = 0; row < tickets.rows().size(); row++) {
            String title = tickets.text(row, "title");
            // No personal data: the description says nothing the title does not.
            assertThat(tickets.text(row, "description")).isEqualTo(title + ".");
            assertThat(title.length()).as(title).isLessThanOrEqualTo(150);
            assertThat(title).doesNotContain(";").doesNotContain("'").doesNotContain("\\").doesNotContain("\"")
                    .doesNotContain("--").doesNotContain("/*").doesNotContain("#").doesNotContain("<")
                    .doesNotContain(">").doesNotContain("@").doesNotContainPattern("\\d{4,}");
            assertThat(title.chars().allMatch(c -> c >= 32 && c < 127)).as("plain ASCII: " + title).isTrue();
        }
    }

    @Test
    void theTotalsOfTheWalkthroughComeOutOfTheSeededTickets() throws IOException {
        Map<String, Insert> seeded = inserts();
        Insert demo = seeded.get("tickets");
        Insert tickets = history("tickets");
        // The eight demo tickets leave these to the column defaults: OPEN, nobody assigned, not rated.
        assertThat(demo.columns()).doesNotContain("status", "assignee_id", "rating", "priority_source");

        // Status: 17 tickets, 8 open, none in progress, 2 resolved, 6 closed, 1 cancelled.
        Map<String, Long> statuses = counted(column(tickets, "status"));
        statuses.merge("OPEN", (long) demo.rows().size(), Long::sum);
        assertThat(statuses).containsOnly(Map.entry("OPEN", 8L), Map.entry("RESOLVED", 2L),
                Map.entry("CLOSED", 6L), Map.entry("CANCELLED", 1L));
        assertThat(statuses.values().stream().mapToLong(Long::longValue).sum()).isEqualTo(17);

        // Category, by name.
        Map<Long, String> categoryNames = byId(seeded.get("categories"), "name");
        List<String> categories = new ArrayList<>();
        for (Insert insert : List.of(demo, tickets)) {
            for (String categoryId : column(insert, "category_id")) {
                categories.add(categoryNames.get(Long.parseLong(categoryId)));
            }
        }
        assertThat(counted(categories)).containsOnly(Map.entry("Network", 5L), Map.entry("Projector / AV", 3L),
                Map.entry("Account", 2L), Map.entry("Software", 2L), Map.entry("Printer", 2L),
                Map.entry("Facilities / Access", 2L), Map.entry("Lab PC", 1L));

        // Source: the eight demo tickets are assessed by the rules after the start, which makes 16 and 1.
        assertThat(counted(column(tickets, "priority_source"))).containsOnly(Map.entry("RULES", 8L),
                Map.entry("ADMIN", 1L));

        // Rating: 3.6 from 5 ratings.
        List<Long> ratings = column(tickets, "rating").stream().filter(rating -> !rating.equals("NULL"))
                .map(Long::parseLong).toList();
        assertThat(ratings).containsExactly(5L, 4L, 3L, 4L, 2L);
        assertThat(ratings.stream().mapToLong(Long::longValue).average().orElseThrow()).isEqualTo(3.6);

        // Staff: tickets assigned, tickets resolved or closed, and the ratings of each technician.
        Map<Long, String> names = byId(seeded.get("users"), "name");
        Map<String, List<String>> ratingsOf = new LinkedHashMap<>();
        Map<String, Long> assigned = new LinkedHashMap<>();
        Map<String, Long> resolved = new LinkedHashMap<>();
        for (int row = 0; row < tickets.rows().size(); row++) {
            String assignee = tickets.value(row, "assignee_id").text();
            if (assignee.equals("NULL")) {
                continue;
            }
            String name = names.get(Long.parseLong(assignee));
            assigned.merge(name, 1L, Long::sum);
            if (List.of("RESOLVED", "CLOSED").contains(tickets.text(row, "status"))) {
                resolved.merge(name, 1L, Long::sum);
            }
            String rating = tickets.value(row, "rating").text();
            if (!rating.equals("NULL")) {
                ratingsOf.computeIfAbsent(name, key -> new ArrayList<>()).add(rating);
            }
        }
        assertThat(assigned).containsOnly(Map.entry("Farid Rahman", 4L), Map.entry("Tan Mei Ling", 3L),
                Map.entry("Kumar Subramaniam", 1L));
        assertThat(resolved).isEqualTo(assigned);
        // Averages 4.0, 4.0 and 2.0.
        assertThat(ratingsOf).containsOnly(Map.entry("Farid Rahman", List.of("5", "3")),
                Map.entry("Tan Mei Ling", List.of("4", "4")), Map.entry("Kumar Subramaniam", List.of("2")));

        // The first technician's own page: three closed, one resolved.
        List<String> ofFarid = new ArrayList<>();
        for (int row = 0; row < tickets.rows().size(); row++) {
            if (tickets.value(row, "assignee_id").text().equals("2")) {
                ofFarid.add(tickets.text(row, "status"));
            }
        }
        assertThat(counted(ofFarid)).containsOnly(Map.entry("CLOSED", 3L), Map.entry("RESOLVED", 1L));
    }

    @Test
    void everyHistoryTicketHasItsStatusChangesInOrderMadeByTheRightPeople() throws IOException {
        Insert tickets = history("tickets");
        Insert changes = history("ticket_status_history");
        List<String> resolvedByFarid = new ArrayList<>();
        int at = 0;

        // The rows come in ticket order, so each ticket's changes are read one after the other.
        for (int row = 0; row < tickets.rows().size(); row++) {
            long ticketId = tickets.number(row, "id");
            String status = tickets.text(row, "status");
            String reporter = tickets.value(row, "reporter_id").text();
            String assignee = tickets.value(row, "assignee_id").text();
            String created = tickets.value(row, "created_at").text();

            List<List<String>> expected = new ArrayList<>();
            expected.add(List.of("NULL", "OPEN", reporter, created));
            if (status.equals("CANCELLED")) {
                expected.add(List.of("OPEN", "CANCELLED", reporter, created + " + INTERVAL 2 HOUR"));
            } else {
                expected.add(List.of("OPEN", "IN_PROGRESS", assignee, created + " + INTERVAL 1 HOUR"));
                expected.add(List.of("IN_PROGRESS", "RESOLVED", assignee, created + " + INTERVAL 1 DAY"));
                if (assignee.equals("2")) {
                    resolvedByFarid.add(created + " + INTERVAL 1 DAY");
                }
            }
            if (status.equals("CLOSED")) {
                expected.add(List.of("RESOLVED", "CLOSED", reporter, created + " + INTERVAL 1 DAY + INTERVAL 4 HOUR"));
            }

            for (List<String> change : expected) {
                assertThat(at).as("a change of ticket " + ticketId + " is missing").isLessThan(changes.rows().size());
                assertThat(changes.number(at, "ticket_id")).as("row " + changes.number(at, "id")).isEqualTo(ticketId);
                assertThat(List.of(changes.value(at, "from_status").text(), changes.value(at, "to_status").text(),
                        changes.value(at, "changed_by").text(), changes.value(at, "changed_at").text()))
                        .as("row " + changes.number(at, "id")).isEqualTo(change);
                // The first row has no earlier status: an unquoted NULL, never the text 'NULL'.
                assertThat(changes.value(at, "from_status").quoted()).isEqualTo(!change.get(0).equals("NULL"));
                assertThat(changes.value(at, "note").text()).isEqualTo("NULL");
                at++;
            }
            // The last change leaves the ticket in the status its row has.
            assertThat(changes.text(at - 1, "to_status")).as("last change of " + ticketId).isEqualTo(status);
        }
        assertThat(at).as("no change belongs to another ticket").isEqualTo(changes.rows().size());

        // The first technician's resolutions: 26, 19, 9 and 3 days ago.
        assertThat(resolvedByFarid).containsExactly("NOW() - INTERVAL 27 DAY + INTERVAL 1 DAY",
                "NOW() - INTERVAL 20 DAY + INTERVAL 1 DAY", "NOW() - INTERVAL 10 DAY + INTERVAL 1 DAY",
                "NOW() - INTERVAL 4 DAY + INTERVAL 1 DAY");
    }

    @Test
    void everyHistoryTicketHasARulesDecisionAndTicket104AnAdminOverrideAfterIt() throws IOException {
        Insert tickets = history("tickets");
        Insert decisions = history("ai_decisions");
        Map<Long, List<Integer>> rowsOf = new LinkedHashMap<>();
        for (int row = 0; row < decisions.rows().size(); row++) {
            rowsOf.computeIfAbsent(decisions.number(row, "ticket_id"), key -> new ArrayList<>()).add(row);
            assertThat(decisions.value(row, "model").text()).isEqualTo("NULL");
            assertThat(decisions.value(row, "model").quoted()).isFalse();
            assertThat(decisions.value(row, "danger_now").text()).isEqualTo("FALSE");
            assertThat(decisions.value(row, "sole_access_lost").text()).isEqualTo("FALSE");
            assertThat(decisions.text(row, "reason").length()).isBetween(1, 200);
            assertThat(decisions.text(row, "reason")).doesNotContain(";").doesNotContain("'").doesNotContain("--");
        }

        for (int row = 0; row < tickets.rows().size(); row++) {
            long ticketId = tickets.number(row, "id");
            String created = tickets.value(row, "created_at").text();
            List<Integer> own = rowsOf.get(ticketId);
            assertThat(own).as("decisions of " + ticketId).hasSize(ticketId == 104 ? 2 : 1);

            // The rules, one minute after the ticket was reported.
            int first = own.get(0);
            assertThat(decisions.text(first, "source")).isEqualTo("RULES");
            assertThat(decisions.text(first, "reason")).isEqualTo("Seeded history: rule score");
            assertThat(decisions.value(first, "created_at").text()).isEqualTo(created + " + INTERVAL 1 MINUTE");

            // The last decision is the one the ticket shows.
            int last = own.get(own.size() - 1);
            assertThat(decisions.text(last, "priority")).as("priority of " + ticketId)
                    .isEqualTo(tickets.text(row, "priority"));
            assertThat(decisions.number(last, "score")).as("score of " + ticketId)
                    .isEqualTo(tickets.number(row, "priority_score"));
            assertThat(decisions.text(last, "source")).as("source of " + ticketId)
                    .isEqualTo(tickets.text(row, "priority_source"));
        }
        assertThat(rowsOf.keySet()).containsExactly(101L, 102L, 103L, 104L, 105L, 106L, 107L, 108L, 109L);

        // Ticket 104: the rules said MEDIUM, an admin raised it to HIGH half an hour after the report.
        int rules = rowsOf.get(104L).get(0);
        int admin = rowsOf.get(104L).get(1);
        assertThat(List.of(decisions.text(rules, "priority"), decisions.value(rules, "score").text()))
                .containsExactly("MEDIUM", "55");
        assertThat(List.of(decisions.text(admin, "priority"), decisions.value(admin, "score").text(),
                decisions.text(admin, "source"), decisions.text(admin, "reason")))
                .containsExactly("HIGH", "75", "ADMIN", "Seeded history: admin raised the priority");
        assertThat(decisions.value(admin, "created_at").text())
                .isEqualTo("NOW() - INTERVAL 16 DAY + INTERVAL 30 MINUTE");
        assertThat(decisions.number(admin, "id")).isGreaterThan(decisions.number(rules, "id"));
    }

    @Test
    void theHistoryStatementsArriveWholeWhenSpringCutsTheScript() throws IOException, SQLException {
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.getUpdateCount()).thenReturn(-1);
        when(statement.getMoreResults()).thenReturn(false);

        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new FileSystemResource(DATA), StandardCharsets.UTF_8));

        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(statement, org.mockito.Mockito.times(8)).execute(sent.capture());
        List<String> statements = sent.getAllValues();
        // One row per opening bracket that starts a line of values: 9 tickets, 32 changes, 10 decisions.
        assertThat(statements.get(5)).startsWith("INSERT INTO tickets").contains("(101, ").contains("(109, ");
        assertThat(statements.get(5).split("\\(\\d{3}, '", -1).length - 1).isEqualTo(9);
        assertThat(statements.get(6)).startsWith("INSERT INTO ticket_status_history");
        assertThat(statements.get(6).split("\\(\\d{3}, \\d{3}, ", -1).length - 1).isEqualTo(32);
        assertThat(statements.get(7)).startsWith("INSERT INTO ai_decisions");
        assertThat(statements.get(7).split("\\(\\d{3}, \\d{3}, '", -1).length - 1).isEqualTo(10);
    }
}
