package com.rootcause.fixdesk.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Reads the demo history appended to data.sql (tickets 101-109, their status history
 * and decisions) and checks it against the schema rules, the earlier seed rows and
 * the figures the walkthrough of the plan expects.
 */
class ReportSeedDataQaTest {

    private static final Path DATA = Path.of("src/main/resources/data.sql");

    private record Ticket(int id, int category, int location, int reporter, Integer assignee, String status,
                          String priority, int score, String source, String note, Integer rating, int daysAgo,
                          boolean closedAt) {
    }

    private record History(int id, int ticket, String from, String to, int by, int daysAgo, String plus) {
    }

    private record Decision(int id, int ticket, String priority, int score, String source, int daysAgo, String plus) {
    }

    private static final Map<Integer, Ticket> TICKETS = new LinkedHashMap<>();
    private static final List<History> HISTORY = new ArrayList<>();
    private static final List<Decision> DECISIONS = new ArrayList<>();

    private static final Pattern TICKET = Pattern.compile(
            "\\((1\\d\\d), '[^']*', '[^']*',\\s*(\\d), (\\d), (\\d), (\\d|NULL), '(\\w+)', '(\\w+)', (\\d+), '(\\w+)', "
                    + "FALSE, TRUE, 'NONE', FALSE, FALSE, (NULL|'[^']*'), (\\d|NULL),\\s*"
                    + "NOW\\(\\) - INTERVAL (\\d+) DAY, (NULL|NOW\\(\\) - INTERVAL \\d+ DAY \\+ INTERVAL 1 DAY \\+ INTERVAL 4 HOUR)\\)");
    private static final Pattern HISTORY_ROW = Pattern.compile(
            "\\((1\\d\\d), (1\\d\\d), (NULL|'\\w+'),\\s*'(\\w+)',\\s*(\\d), NULL, NOW\\(\\) - INTERVAL (\\d+) DAY([^)]*)\\)");
    private static final Pattern DECISION_ROW = Pattern.compile(
            "\\((1\\d\\d), (1\\d\\d), '(\\w+)',\\s*(\\d+), '[^']*', FALSE, FALSE, '(\\w+)', NULL, NOW\\(\\) - INTERVAL (\\d+) DAY([^)]*)\\)");

    @BeforeAll
    static void read() throws IOException {
        String sql = Files.readString(DATA);
        int start = sql.indexOf("-- Demo history");
        assertThat(start).as("the demo history block").isPositive();
        String block = sql.substring(start);
        String tickets = block.substring(block.indexOf("INSERT INTO tickets"), block.indexOf("INSERT INTO ticket_status_history"));
        String history = block.substring(block.indexOf("INSERT INTO ticket_status_history"), block.indexOf("INSERT INTO ai_decisions"));
        String decisions = block.substring(block.indexOf("INSERT INTO ai_decisions"));

        Matcher t = TICKET.matcher(tickets);
        while (t.find()) {
            TICKETS.put(Integer.valueOf(t.group(1)), new Ticket(Integer.parseInt(t.group(1)),
                    Integer.parseInt(t.group(2)), Integer.parseInt(t.group(3)), Integer.parseInt(t.group(4)),
                    "NULL".equals(t.group(5)) ? null : Integer.valueOf(t.group(5)), t.group(6), t.group(7),
                    Integer.parseInt(t.group(8)), t.group(9), t.group(10),
                    "NULL".equals(t.group(11)) ? null : Integer.valueOf(t.group(11)), Integer.parseInt(t.group(12)),
                    !"NULL".equals(t.group(13))));
        }
        Matcher h = HISTORY_ROW.matcher(history);
        while (h.find()) {
            HISTORY.add(new History(Integer.parseInt(h.group(1)), Integer.parseInt(h.group(2)),
                    "NULL".equals(h.group(3)) ? null : h.group(3).replace("'", ""), h.group(4),
                    Integer.parseInt(h.group(5)), Integer.parseInt(h.group(6)), h.group(7).strip()));
        }
        Matcher d = DECISION_ROW.matcher(decisions);
        while (d.find()) {
            DECISIONS.add(new Decision(Integer.parseInt(d.group(1)), Integer.parseInt(d.group(2)), d.group(3),
                    Integer.parseInt(d.group(4)), d.group(5), Integer.parseInt(d.group(6)), d.group(7).strip()));
        }
    }

    @Test
    void everyRowWasRead() {
        assertThat(TICKETS.keySet()).containsExactly(101, 102, 103, 104, 105, 106, 107, 108, 109);
        assertThat(HISTORY).hasSize(32).extracting(History::id).doesNotHaveDuplicates();
        assertThat(HISTORY.get(0).id()).isEqualTo(101);
        assertThat(HISTORY.get(31).id()).isEqualTo(132);
        assertThat(DECISIONS).hasSize(10).extracting(Decision::id).doesNotHaveDuplicates();
    }

    @Test
    void foreignKeysPointAtSeededRowsAndAssigneesAreTechnicians() {
        for (Ticket t : TICKETS.values()) {
            assertThat(t.category()).as("category of " + t.id()).isBetween(1, 7);
            assertThat(t.location()).as("location of " + t.id()).isBetween(1, 8);
            assertThat(t.reporter()).as("reporter of " + t.id()).isBetween(5, 8);
            if (t.assignee() != null) {
                assertThat(t.assignee()).as("assignee of " + t.id()).isBetween(2, 4);
            }
        }
        for (History h : HISTORY) {
            assertThat(TICKETS).containsKey(h.ticket());
            assertThat(h.by()).isBetween(1, 8);
        }
        for (Decision d : DECISIONS) {
            assertThat(TICKETS).containsKey(d.ticket());
        }
    }

    @Test
    void checkConstraintsHold() {
        for (Ticket t : TICKETS.values()) {
            assertThat(t.status()).isIn("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED");
            assertThat(t.priority()).isIn("PENDING", "LOW", "MEDIUM", "HIGH", "CRITICAL");
            assertThat(t.source()).isIn("AI", "RULES", "ADMIN");
            if (t.rating() != null) {
                assertThat(t.rating()).isBetween(1, 5);
            }
        }
        for (History h : HISTORY) {
            assertThat(h.to()).isIn("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED", "CANCELLED");
        }
        for (Decision d : DECISIONS) {
            assertThat(d.source()).isIn("AI", "RULES", "ADMIN");
            assertThat(d.priority()).isIn("LOW", "MEDIUM", "HIGH", "CRITICAL");
        }
    }

    @Test
    void eachTicketsStatusMatchesTheLastRowOfItsHistoryAndTheChainIsUnbroken() {
        for (Ticket t : TICKETS.values()) {
            List<History> own = HISTORY.stream().filter(h -> h.ticket() == t.id()).toList();
            assertThat(own).as("history of " + t.id()).isNotEmpty();
            assertThat(own.get(0).from()).isNull();
            assertThat(own.get(0).to()).isEqualTo("OPEN");
            assertThat(own.get(0).by()).as("the reporter opens " + t.id()).isEqualTo(t.reporter());
            assertThat(own.get(0).plus()).isEmpty();
            for (int i = 1; i < own.size(); i++) {
                assertThat(own.get(i).from()).as("chain of " + t.id()).isEqualTo(own.get(i - 1).to());
                assertThat(own.get(i).daysAgo()).isEqualTo(t.daysAgo());
            }
            assertThat(own.get(own.size() - 1).to()).as("status of " + t.id()).isEqualTo(t.status());
            for (History h : own) {
                if ("IN_PROGRESS".equals(h.to()) || "RESOLVED".equals(h.to())) {
                    assertThat(h.by()).as("the assignee works on " + t.id()).isEqualTo(t.assignee());
                }
                if ("CLOSED".equals(h.to()) || "CANCELLED".equals(h.to())) {
                    assertThat(h.by()).as("the reporter ends " + t.id()).isEqualTo(t.reporter());
                }
            }
        }
    }

    @Test
    void closedAtRatingAndNoteFitTheStatus() {
        for (Ticket t : TICKETS.values()) {
            assertThat(t.closedAt()).as("closed_at of " + t.id()).isEqualTo("CLOSED".equals(t.status()));
            if (t.rating() != null) {
                assertThat(t.status()).as("only a closed ticket is rated: " + t.id()).isEqualTo("CLOSED");
            }
            boolean fixed = "RESOLVED".equals(t.status()) || "CLOSED".equals(t.status());
            assertThat(t.note().equals("NULL")).as("resolution_note of " + t.id()).isEqualTo(!fixed);
            if ("CLOSED".equals(t.status())) {
                History closing = HISTORY.stream().filter(h -> h.ticket() == t.id() && "CLOSED".equals(h.to()))
                        .findFirst().orElseThrow();
                assertThat(closing.plus()).isEqualTo("+ INTERVAL 1 DAY + INTERVAL 4 HOUR");
            }
        }
    }

    @Test
    void theLatestDecisionOfEachTicketGivesItsPriorityScoreAndSource() {
        for (Ticket t : TICKETS.values()) {
            List<Decision> own = DECISIONS.stream().filter(d -> d.ticket() == t.id()).toList();
            Decision latest = own.get(own.size() - 1);
            assertThat(latest.priority()).as("priority of " + t.id()).isEqualTo(t.priority());
            assertThat(latest.score()).as("score of " + t.id()).isEqualTo(t.score());
            assertThat(latest.source()).as("source of " + t.id()).isEqualTo(t.source());
            assertThat(latest.daysAgo()).isEqualTo(t.daysAgo());
        }
    }

    @Test
    void theWalkthroughFiguresOfThePlanFollowFromTheRows() {
        // Staff: assigned, resolved (RESOLVED or CLOSED), ratings.
        Map<Integer, long[]> staff = new TreeMap<>();
        Map<Integer, List<Integer>> ratings = new HashMap<>();
        for (Ticket t : TICKETS.values()) {
            if (t.assignee() == null) {
                continue;
            }
            long[] s = staff.computeIfAbsent(t.assignee(), k -> new long[2]);
            s[0]++;
            if ("RESOLVED".equals(t.status()) || "CLOSED".equals(t.status())) {
                s[1]++;
            }
            if (t.rating() != null) {
                ratings.computeIfAbsent(t.assignee(), k -> new ArrayList<>()).add(t.rating());
            }
        }
        assertThat(staff.get(2)).containsExactly(4, 4);
        assertThat(staff.get(3)).containsExactly(3, 3);
        assertThat(staff.get(4)).containsExactly(1, 1);
        assertThat(ratings.get(2)).containsExactlyInAnyOrder(5, 3);
        assertThat(ratings.get(3)).containsExactlyInAnyOrder(4, 4);
        assertThat(ratings.get(4)).containsExactly(2);
        double all = TICKETS.values().stream().filter(t -> t.rating() != null).mapToInt(Ticket::rating).average()
                .orElseThrow();
        assertThat(RatingSummary.oneDecimal(all)).isEqualTo("3.6");

        // Status of the 9 history tickets: RESOLVED 2, CLOSED 6, CANCELLED 1 (plus 8 seeded OPEN tickets = 17).
        assertThat(TICKETS.values().stream().filter(t -> t.status().equals("CLOSED")).count()).isEqualTo(6);
        assertThat(TICKETS.values().stream().filter(t -> t.status().equals("RESOLVED")).count()).isEqualTo(2);
        assertThat(TICKETS.values().stream().filter(t -> t.status().equals("CANCELLED")).count()).isEqualTo(1);
        // All within the default 30-day range.
        assertThat(TICKETS.values()).allMatch(t -> t.daysAgo() <= 29);
        // Technician 2 (Farid) resolved 26, 19, 9 and 3 days ago.
        List<Integer> faridResolved = HISTORY.stream().filter(h -> h.by() == 2 && "RESOLVED".equals(h.to()))
                .map(h -> h.daysAgo() - 1).sorted((a, b) -> b - a).toList();
        assertThat(faridResolved).containsExactly(26, 19, 9, 3);
        // Sources: RULES 8 of the history tickets, ADMIN 1.
        assertThat(TICKETS.values().stream().filter(t -> t.source().equals("ADMIN")).count()).isEqualTo(1);
    }
}
